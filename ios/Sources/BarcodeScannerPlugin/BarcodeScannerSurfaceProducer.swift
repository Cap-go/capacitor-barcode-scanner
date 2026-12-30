import AVFoundation
import CoreVideo
import Foundation
import QuartzCore
import UIKit
import Vision

#if canImport(CapgoNativeSurfaceCore)
import CapgoNativeSurfaceCore
#elseif canImport(CapgoCapacitorNativeSurface)
import CapgoCapacitorNativeSurface
#endif

#if canImport(CapgoNativeSurfaceCore) || canImport(CapgoCapacitorNativeSurface)

/// Mode A GPU-to-Canvas live barcode scanner producer (`barcode-scanner`).
///
/// Streams NV12 camera `CVPixelBuffer` frames zero-copy into `NativeSurfaceSink`
/// while running throttled Apple Vision (`VNDetectBarcodesRequest`) decoding on a
/// background queue and emitting matches via `onBarcodeScanned`.
public final class BarcodeScannerSurfaceProducer: NSObject, NativeSurfaceProducer {
    static func rotationAngle(
        for orientation: UIInterfaceOrientation,
        position: AVCaptureDevice.Position
    ) -> CGFloat {
        switch orientation {
        case .landscapeLeft:
            return position == .front ? 0 : 180
        case .landscapeRight:
            return position == .front ? 180 : 0
        case .portraitUpsideDown:
            return 270
        default:
            return 90
        }
    }

    public let producerType = "barcode-scanner"
    public var allowsDynamicBufferSize: Bool { true }

    public var onBarcodeScanned: ((_ surfaceId: String, _ barcodes: [[String: Any]]) -> Void)?

    private let sessionQueue = DispatchQueue(
        label: "app.capgo.barcode_scanner.surface.session",
        qos: .userInteractive
    )
    private let visionQueue = DispatchQueue(
        label: "app.capgo.barcode_scanner.surface.vision",
        qos: .userInitiated
    )
    private let stateLock = NSLock()

    private weak var sink: NativeSurfaceSink?
    // Access the scene and its observation only on the main queue.
    private weak var observedScene: UIWindowScene?
    private var geometryObservation: NSKeyValueObservation?
    private weak var videoConnection: AVCaptureConnection?
    private var captureSession: AVCaptureSession?
    private var captureDevice: AVCaptureDevice?
    private var config: NativeSurfaceConfig?

    private var requestedFormats: [String]?
    private var scanIntervalSeconds: Double = 0.15
    private var lastScanTime: CFTimeInterval = 0
    private var isScanningPaused = false
    private var isVisionBusy = false
    private var setupGeneration = 0
    private var nextFrameTime: CFTimeInterval = 0
    private var isRunning = false
    private var currentPosition: AVCaptureDevice.Position = .back
    private var isTorchEnabled = false
    private var currentZoomFactor: CGFloat = 1.0

    private var fallbackTimer: DispatchSourceTimer?
    private var fallbackPool: CVPixelBufferPool?
    private var fallbackFrameCount: Int = 0

    public func start(config: NativeSurfaceConfig, sink: NativeSurfaceSink) throws {
        let generation = applyInitialOptions(from: config)

        for name in [UIDevice.orientationDidChangeNotification, UIScene.didActivateNotification] {
            NotificationCenter.default.addObserver(
                self,
                selector: #selector(handleOrientationChange),
                name: name,
                object: nil
            )
        }

        sessionQueue.async { [weak self, weak sink] in
            self?.sink = sink
            self?.configureAndStartCamera(config: config, generation: generation)
        }
    }

    public func resize(width: Int, height: Int) {
        handleOrientationChange()
    }

    public func stop() {
        NotificationCenter.default.removeObserver(self)
        DispatchQueue.main.async { [weak self] in
            self?.geometryObservation = nil
            self?.observedScene = nil
        }

        stateLock.lock()
        setupGeneration += 1
        isRunning = false
        isVisionBusy = false
        stateLock.unlock()

        sessionQueue.async {
            self.teardownActiveCapture()
            self.sink = nil
        }
    }

    public func handleCommand(_ command: String, payload: [String: String]) -> [String: Any]? {
        switch command {
        case "flip", "switchCamera":
            return handleFlipCommand(payload: payload)
        case "setTorch":
            return handleSetTorchCommand(payload: payload)
        case "setZoom":
            return handleSetZoomCommand(payload: payload)
        case "pauseScanning":
            return updatePausedState(true)
        case "resumeScanning":
            return updatePausedState(false)
        case "setFormats":
            return handleSetFormatsCommand(payload: payload)
        default:
            return nil
        }
    }

    private func applyInitialOptions(from config: NativeSurfaceConfig) -> Int {
        let lensValue = (config.options["lensFacing"] ?? config.options["position"] ?? "back").lowercased()
        let formats = Self.parseFormats(config.options["formats"])
        let intervalMs = Double(config.options["scanIntervalMs"] ?? config.options["throttleMs"] ?? "150") ?? 150
        let paused = Self.parseBool(config.options["paused"]) ?? false
        let torch = Self.parseBool(config.options["torch"]) ?? false
        let zoom = CGFloat(Double(config.options["zoom"] ?? "1.0") ?? 1.0)

        stateLock.lock()
        self.config = config
        self.currentPosition = lensValue == "front" ? .front : .back
        self.requestedFormats = formats
        self.scanIntervalSeconds = max(0.05, intervalMs / 1000.0)
        self.isScanningPaused = paused
        self.isTorchEnabled = torch
        self.currentZoomFactor = max(1.0, zoom)
        self.lastScanTime = 0
        self.isVisionBusy = false
        self.isRunning = true
        setupGeneration += 1
        defer { stateLock.unlock() }
        return setupGeneration
    }

    private func teardownActiveCapture() {
        fallbackTimer?.cancel()
        fallbackTimer = nil
        fallbackPool = nil

        if let device = captureDevice, device.hasTorch, device.torchMode != .off {
            do {
                try device.lockForConfiguration()
                device.torchMode = .off
                device.unlockForConfiguration()
            } catch {
                // Best-effort torch cleanup during stop.
            }
        }

        captureSession?.stopRunning()
        captureSession = nil
        captureDevice = nil
        videoConnection = nil
    }
}

// MARK: - Commands

private extension BarcodeScannerSurfaceProducer {
    func handleFlipCommand(payload: [String: String]) -> [String: Any] {
        stateLock.lock()
        let currentPos = currentPosition
        let requested = (payload["lensFacing"] ?? payload["position"])?.lowercased()
        let nextPos: AVCaptureDevice.Position
        if requested == "front" {
            nextPos = .front
        } else if requested == "back" {
            nextPos = .back
        } else {
            nextPos = currentPos == .front ? .back : .front
        }
        setupGeneration += 1
        let generation = setupGeneration
        currentPosition = nextPos
        if nextPos == .front {
            isTorchEnabled = false
        }
        currentZoomFactor = 1.0
        let activeConfig = config
        stateLock.unlock()

        let lensName = nextPos == .front ? "front" : "back"
        sessionQueue.async { [weak self] in
            guard let self = self, let baseConfig = activeConfig else { return }
            var updatedOptions = baseConfig.options
            updatedOptions["lensFacing"] = lensName
            updatedOptions["position"] = lensName
            let nextConfig = NativeSurfaceConfig(
                surfaceId: baseConfig.surfaceId,
                width: baseConfig.width,
                height: baseConfig.height,
                fps: baseConfig.fps,
                bitrate: baseConfig.bitrate,
                stackedAlpha: baseConfig.stackedAlpha,
                options: updatedOptions
            )
            self.stateLock.lock()
            let active = self.isRunning && self.setupGeneration == generation
            if active { self.config = nextConfig }
            self.stateLock.unlock()
            guard active else { return }
            self.configureAndStartCamera(config: nextConfig, generation: generation)
        }
        return ["lensFacing": lensName, "position": lensName]
    }

    func handleSetTorchCommand(payload: [String: String]) -> [String: Any] {
        stateLock.lock()
        let nextState = Self.parseBool(payload["enabled"]) ?? !isTorchEnabled
        isTorchEnabled = nextState
        stateLock.unlock()

        sessionQueue.async { [weak self] in
            self?.applyTorchMode(enabled: nextState)
        }
        return ["enabled": nextState]
    }

    func handleSetZoomCommand(payload: [String: String]) -> [String: Any] {
        let rawZoom = Double(payload["zoom"] ?? payload["factor"] ?? "1.0") ?? 1.0
        let requestedZoom = CGFloat(max(1.0, rawZoom))

        stateLock.lock()
        currentZoomFactor = requestedZoom
        stateLock.unlock()

        sessionQueue.async { [weak self] in
            self?.applyZoomFactor(requestedZoom)
        }
        return ["zoom": Double(requestedZoom)]
    }

    func updatePausedState(_ paused: Bool) -> [String: Any] {
        stateLock.lock()
        isScanningPaused = paused
        stateLock.unlock()
        return ["paused": paused]
    }

    func handleSetFormatsCommand(payload: [String: String]) -> [String: Any] {
        let parsed = Self.parseFormats(payload["formats"])
        stateLock.lock()
        requestedFormats = parsed
        stateLock.unlock()
        return ["formats": parsed ?? []]
    }
}

// MARK: - Capture Session & Orientation

private extension BarcodeScannerSurfaceProducer {
    func configureAndStartCamera(config: NativeSurfaceConfig, generation: Int) {
        stateLock.lock()
        let position = currentPosition
        let stillRunning = isRunning && setupGeneration == generation
        stateLock.unlock()
        guard stillRunning else { return }

        teardownActiveCapture()
        nextFrameTime = 0
        let discovery = AVCaptureDevice.DiscoverySession(
            deviceTypes: [.builtInWideAngleCamera, .builtInDualCamera, .builtInTripleCamera],
            mediaType: .video,
            position: position
        )

        guard let device = discovery.devices.first ?? AVCaptureDevice.default(for: .video) else {
            startSimulatorFallback(config: config)
            return
        }

        let authStatus = AVCaptureDevice.authorizationStatus(for: .video)
        if authStatus == .denied || authStatus == .restricted {
            startSimulatorFallback(config: config)
            return
        }

        if authStatus == .notDetermined {
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                self?.sessionQueue.async {
                    guard let self = self else { return }
                    self.stateLock.lock()
                    let active = self.isRunning && self.setupGeneration == generation
                    self.stateLock.unlock()
                    guard active else { return }
                    if granted {
                        self.startCaptureSession(device: device, config: config)
                    } else {
                        self.startSimulatorFallback(config: config)
                    }
                }
            }
            return
        }

        startCaptureSession(device: device, config: config)
    }

    func startCaptureSession(device: AVCaptureDevice, config: NativeSurfaceConfig) {
        let session = AVCaptureSession()
        session.beginConfiguration()

        let preferredPreset: AVCaptureSession.Preset = config.width >= 1280 ? .hd1280x720 : .vga640x480
        if session.canSetSessionPreset(preferredPreset) {
            session.sessionPreset = preferredPreset
        }

        do {
            let input = try AVCaptureDeviceInput(device: device)
            guard session.canAddInput(input) else {
                session.commitConfiguration()
                startSimulatorFallback(config: config)
                return
            }
            session.addInput(input)
        } catch {
            session.commitConfiguration()
            startSimulatorFallback(config: config)
            return
        }

        let output = AVCaptureVideoDataOutput()
        output.videoSettings = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange
        ]
        output.alwaysDiscardsLateVideoFrames = true
        output.setSampleBufferDelegate(self, queue: sessionQueue)

        if session.canAddOutput(output) {
            session.addOutput(output)
        }

        if let connection = output.connection(with: .video) {
            videoConnection = connection
            if connection.isVideoMirroringSupported {
                connection.automaticallyAdjustsVideoMirroring = false
                connection.isVideoMirrored = device.position == .front
            }
        }

        session.commitConfiguration()
        captureDevice = device
        captureSession = session

        configureDeviceDefaults(device)
        session.startRunning()
        handleOrientationChange()
    }

    func configureDeviceDefaults(_ device: AVCaptureDevice) {
        stateLock.lock()
        let shouldEnableTorch = isTorchEnabled
        let targetZoom = currentZoomFactor
        stateLock.unlock()

        do {
            try device.lockForConfiguration()
            defer { device.unlockForConfiguration() }
            if device.isFocusModeSupported(.continuousAutoFocus) {
                device.focusMode = .continuousAutoFocus
            }
            if device.hasTorch, device.isTorchAvailable {
                device.torchMode = shouldEnableTorch ? .on : .off
            }
            let maxZoom = min(device.activeFormat.videoMaxZoomFactor, 10.0)
            device.videoZoomFactor = min(max(1.0, targetZoom), maxZoom)
        } catch {
            // Best-effort camera defaults.
        }
    }

    func applyTorchMode(enabled: Bool) {
        guard let device = captureDevice, device.hasTorch, device.isTorchAvailable else { return }
        do {
            try device.lockForConfiguration()
            device.torchMode = enabled ? .on : .off
            device.unlockForConfiguration()
        } catch {
            // Best-effort torch update.
        }
    }

    func applyZoomFactor(_ requestedZoom: CGFloat) {
        guard let device = captureDevice else { return }
        let maxZoom = min(device.activeFormat.videoMaxZoomFactor, 10.0)
        let clampedZoom = min(max(1.0, requestedZoom), maxZoom)
        do {
            try device.lockForConfiguration()
            device.videoZoomFactor = clampedZoom
            device.unlockForConfiguration()
        } catch {
            // Best-effort zoom update.
        }
    }

    @objc func handleOrientationChange() {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.stateLock.lock()
            let running = self.isRunning
            self.stateLock.unlock()
            guard running, let activeScene = UIApplication.shared.connectedScenes
                .compactMap({ $0 as? UIWindowScene })
                .first(where: { $0.activationState == .foregroundActive }) else { return }
            if self.observedScene !== activeScene {
                self.observedScene = activeScene
                self.geometryObservation = activeScene.observe(\.effectiveGeometry) { [weak self] _, _ in
                    self?.handleOrientationChange()
                }
            }
            let interfaceOrientation = activeScene.effectiveGeometry.interfaceOrientation
            guard interfaceOrientation != .unknown else { return }
            self.sessionQueue.async { [weak self] in
                guard let self = self, let connection = self.videoConnection,
                      let device = self.captureDevice else { return }
                let changed = self.applyConnectionOrientation(
                    connection: connection,
                    position: device.position,
                    interfaceOrientation: interfaceOrientation
                )
                if changed {
                    self.sink?.requestKeyFrame()
                }
            }
        }
    }

    @discardableResult
    func applyConnectionOrientation(
        connection: AVCaptureConnection,
        position: AVCaptureDevice.Position,
        interfaceOrientation: UIInterfaceOrientation
    ) -> Bool {
        if #available(iOS 17.0, *) {
            let angle = Self.rotationAngle(for: interfaceOrientation, position: position)
            guard connection.isVideoRotationAngleSupported(angle),
                  connection.videoRotationAngle != angle else {
                return false
            }
            connection.videoRotationAngle = angle
            return true
        }

        let target = Self.legacyVideoOrientation(for: interfaceOrientation)
        guard connection.isVideoOrientationSupported,
              connection.videoOrientation != target else {
            return false
        }
        connection.videoOrientation = target
        return true
    }

    static func legacyVideoOrientation(for orientation: UIInterfaceOrientation) -> AVCaptureVideoOrientation {
        switch orientation {
        case .landscapeLeft:
            return .landscapeLeft
        case .landscapeRight:
            return .landscapeRight
        case .portraitUpsideDown:
            return .portraitUpsideDown
        default:
            return .portrait
        }
    }
}

// MARK: - Sample Buffer Delegate & Vision Decoding

extension BarcodeScannerSurfaceProducer: AVCaptureVideoDataOutputSampleBufferDelegate {
    public func captureOutput(
        _ output: AVCaptureOutput,
        didOutput sampleBuffer: CMSampleBuffer,
        from connection: AVCaptureConnection
    ) {
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer),
              let activeSink = sink else {
            return
        }

        let now = CACurrentMediaTime()
        stateLock.lock()
        let fps = max(1, config?.fps ?? 30)
        let active = isRunning
        stateLock.unlock()
        guard active, connection === videoConnection else { return }
        if now >= nextFrameTime {
            let interval = 1.0 / Double(fps)
            nextFrameTime = (now - nextFrameTime >= interval ? now : nextFrameTime) + interval
            activeSink.pushPixelBuffer(pixelBuffer, presentationTimeMs: now * 1000.0)
        }
        scheduleVisionScanIfNeeded(pixelBuffer: pixelBuffer, now: now)
    }

    private func scheduleVisionScanIfNeeded(pixelBuffer: CVPixelBuffer, now: CFTimeInterval) {
        stateLock.lock()
        let shouldScan = isRunning
            && !isScanningPaused
            && !isVisionBusy
            && (now - lastScanTime >= scanIntervalSeconds)
        if !shouldScan {
            stateLock.unlock()
            return
        }
        isVisionBusy = true
        lastScanTime = now
        let formats = requestedFormats
        let surfaceId = config?.surfaceId ?? ""
        let generation = setupGeneration
        stateLock.unlock()

        visionQueue.async { [weak self] in
            guard let self = self else { return }
            defer {
                self.stateLock.lock()
                self.isVisionBusy = false
                self.stateLock.unlock()
            }

            let barcodes = self.detectBarcodes(in: pixelBuffer, formats: formats)
            guard !barcodes.isEmpty else { return }

            self.stateLock.lock()
            let canEmit = self.isRunning && !self.isScanningPaused && self.setupGeneration == generation
            self.stateLock.unlock()

            if canEmit {
                self.onBarcodeScanned?(surfaceId, barcodes)
            }
        }
    }

    private func detectBarcodes(in pixelBuffer: CVPixelBuffer, formats: [String]?) -> [[String: Any]] {
        let request = VNDetectBarcodesRequest()
        let desiredSymbologies = BarcodeFormatMapper.visionSymbologies(from: formats)
        do {
            let supportedSymbologies = Set(try request.supportedSymbologies())
            let filtered = desiredSymbologies.filter { supportedSymbologies.contains($0) }
            if !filtered.isEmpty {
                request.symbologies = filtered
            } else if let formats = formats, !formats.isEmpty {
                return []
            }
            let handler = VNImageRequestHandler(cvPixelBuffer: pixelBuffer, orientation: .up, options: [:])
            try handler.perform([request])
        } catch {
            return []
        }

        let imageWidth = Double(CVPixelBufferGetWidth(pixelBuffer))
        let imageHeight = Double(CVPixelBufferGetHeight(pixelBuffer))
        return (request.results ?? []).compactMap { observation in
            Self.mapObservation(
                observation,
                imageWidth: imageWidth,
                imageHeight: imageHeight,
                formats: formats
            )
        }
    }

    private static func mapObservation(
        _ observation: VNBarcodeObservation,
        imageWidth: Double,
        imageHeight: Double,
        formats: [String]?
    ) -> [String: Any]? {
        guard let rawValue = observation.payloadStringValue else {
            return nil
        }

        let format = BarcodeFormatMapper.formatName(
            from: observation.symbology,
            rawValue: rawValue,
            requestedFormats: formats
        )
        if let formats = formats, !formats.isEmpty, !formats.contains(format) { return nil }
        let normalizedValue = BarcodeFormatMapper.normalizedValue(rawValue: rawValue, format: format)

        let corners: [[Double]] = [
            observation.topLeft,
            observation.topRight,
            observation.bottomRight,
            observation.bottomLeft
        ].map { point in
            [
                Double(point.x) * imageWidth,
                (1.0 - Double(point.y)) * imageHeight
            ]
        }

        return [
            "rawValue": normalizedValue,
            "displayValue": normalizedValue,
            "format": format,
            "cornerPoints": corners
        ]
    }
}

// MARK: - Simulator Fallback Feed & Parsing Helpers

private extension BarcodeScannerSurfaceProducer {
    func startSimulatorFallback(config: NativeSurfaceConfig) {
        let attributes: [CFString: Any] = [
            kCVPixelBufferPixelFormatTypeKey: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey: config.width,
            kCVPixelBufferHeightKey: config.codedHeight,
            kCVPixelBufferIOSurfacePropertiesKey: [:] as CFDictionary
        ]
        var createdPool: CVPixelBufferPool?
        let status = CVPixelBufferPoolCreate(kCFAllocatorDefault, nil, attributes as CFDictionary, &createdPool)
        guard status == kCVReturnSuccess, let pool = createdPool else {
            return
        }
        fallbackPool = pool

        let timer = DispatchSource.makeTimerSource(queue: sessionQueue)
        let intervalMs = max(16, 1000 / max(1, config.fps))
        timer.schedule(deadline: .now(), repeating: .milliseconds(intervalMs))
        timer.setEventHandler { [weak self] in
            self?.emitSimulatorFrame()
        }
        fallbackTimer = timer
        timer.resume()
    }

    func emitSimulatorFrame() {
        guard let pool = fallbackPool, let activeSink = sink else { return }
        var pixelBufferOpt: CVPixelBuffer?
        let status = CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &pixelBufferOpt)
        guard status == kCVReturnSuccess, let pixelBuffer = pixelBufferOpt else { return }

        fallbackFrameCount &+= 1
        renderTestPattern(into: pixelBuffer, frameIndex: fallbackFrameCount)
        activeSink.pushPixelBuffer(pixelBuffer, presentationTimeMs: CACurrentMediaTime() * 1000.0)
    }

    func renderTestPattern(into pixelBuffer: CVPixelBuffer, frameIndex: Int) {
        CVPixelBufferLockBaseAddress(pixelBuffer, [])
        defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, []) }

        guard let baseAddress = CVPixelBufferGetBaseAddress(pixelBuffer) else { return }
        let width = CVPixelBufferGetWidth(pixelBuffer)
        let height = CVPixelBufferGetHeight(pixelBuffer)
        let bytesPerRow = CVPixelBufferGetBytesPerRow(pixelBuffer)
        let pixels = baseAddress.assumingMemoryBound(to: UInt8.self)
        let barWidth = max(1, width / 7)
        let scanLineY = (frameIndex * 5) % max(1, height)
        let palette: [(UInt8, UInt8, UInt8)] = [
            (235, 235, 235), (16, 235, 235), (235, 235, 16),
            (16, 235, 16), (235, 16, 235), (16, 16, 235), (235, 16, 16)
        ]

        for rowIndex in 0..<height {
            let row = pixels + rowIndex * bytesPerRow
            let isScanLine = abs(rowIndex - scanLineY) < 3
            for colIndex in 0..<width {
                let offset = colIndex * 4
                if isScanLine {
                    row[offset] = 72
                    row[offset + 1] = 255
                    row[offset + 2] = 128
                    row[offset + 3] = 255
                } else {
                    let color = palette[min(palette.count - 1, colIndex / barWidth)]
                    row[offset] = color.0
                    row[offset + 1] = color.1
                    row[offset + 2] = color.2
                    row[offset + 3] = 255
                }
            }
        }
    }

    static func parseFormats(_ raw: String?) -> [String]? {
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            return nil
        }
        let parts = raw
            .split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        return parts.isEmpty ? nil : parts
    }

    static func parseBool(_ raw: String?) -> Bool? {
        guard let value = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              !value.isEmpty else {
            return nil
        }
        if value == "true" || value == "1" || value == "yes" {
            return true
        }
        if value == "false" || value == "0" || value == "no" {
            return false
        }
        return nil
    }
}

#endif
