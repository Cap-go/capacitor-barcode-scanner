import AVFoundation
import UIKit

enum BarcodeScannerOutcome {
    case success([[String: Any]])
    case cancelled
    case failure(String)
}

final class BarcodeScannerViewController: UIViewController {
    private let requestedFormats: [String]?
    private let cameraPosition: AVCaptureDevice.Position
    private let completion: (BarcodeScannerOutcome) -> Void

    private let session = AVCaptureSession()
    private let sessionQueue = DispatchQueue(label: "app.capgo.barcode_scanner.session")
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var captureDevice: AVCaptureDevice?
    private var hasDeliveredResult = false
    private var isTorchEnabled = false

    private let overlayLayer = CAShapeLayer()
    private let reticleLayer = CAShapeLayer()
    private let cancelButton = UIButton(type: .system)
    private let torchButton = UIButton(type: .system)
    private let hintLabel = UILabel()

    init(
        formats: [String]?,
        lensFacing: String,
        completion: @escaping (BarcodeScannerOutcome) -> Void
    ) {
        self.requestedFormats = formats
        self.cameraPosition = lensFacing.lowercased() == "front" ? .front : .back
        self.completion = completion
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var preferredStatusBarStyle: UIStatusBarStyle {
        return .lightContent
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        setupOverlayLayers()
        setupControls()
        configureCaptureSession()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
        updatePreviewOrientation()
        updateOverlayPath()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        stopSessionAndTorch()
    }

    private func setupOverlayLayers() {
        overlayLayer.fillRule = .evenOdd
        overlayLayer.fillColor = UIColor.black.withAlphaComponent(0.52).cgColor
        view.layer.addSublayer(overlayLayer)

        reticleLayer.fillColor = UIColor.clear.cgColor
        reticleLayer.strokeColor = UIColor.white.cgColor
        reticleLayer.lineWidth = 3.5
        reticleLayer.lineCap = .round
        reticleLayer.lineJoin = .round
        view.layer.addSublayer(reticleLayer)
    }

    private func setupControls() {
        configurePillButton(cancelButton, symbolName: "xmark", accessibilityLabel: "Cancel scan")
        cancelButton.addTarget(self, action: #selector(handleCancel), for: .touchUpInside)

        configurePillButton(torchButton, symbolName: "flashlight.off.fill", accessibilityLabel: "Toggle flashlight")
        torchButton.addTarget(self, action: #selector(handleToggleTorch), for: .touchUpInside)
        torchButton.isHidden = true

        hintLabel.text = "Point camera at a barcode or QR code"
        hintLabel.textColor = UIColor.white.withAlphaComponent(0.92)
        hintLabel.font = UIFont.systemFont(ofSize: 15, weight: .medium)
        hintLabel.textAlignment = .center
        hintLabel.translatesAutoresizingMaskIntoConstraints = false

        view.addSubview(cancelButton)
        view.addSubview(torchButton)
        view.addSubview(hintLabel)

        NSLayoutConstraint.activate([
            cancelButton.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 16),
            cancelButton.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 16),
            cancelButton.widthAnchor.constraint(equalToConstant: 46),
            cancelButton.heightAnchor.constraint(equalToConstant: 46),

            torchButton.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 16),
            torchButton.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -16),
            torchButton.widthAnchor.constraint(equalToConstant: 46),
            torchButton.heightAnchor.constraint(equalToConstant: 46),

            hintLabel.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 24),
            hintLabel.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -24),
            hintLabel.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -36)
        ])
    }

    private func configurePillButton(_ button: UIButton, symbolName: String, accessibilityLabel: String) {
        let config = UIImage.SymbolConfiguration(pointSize: 18, weight: .semibold)
        button.setImage(UIImage(systemName: symbolName, withConfiguration: config), for: .normal)
        button.tintColor = .white
        button.backgroundColor = UIColor.black.withAlphaComponent(0.55)
        button.layer.cornerRadius = 23
        button.layer.borderWidth = 1
        button.layer.borderColor = UIColor.white.withAlphaComponent(0.22).cgColor
        button.accessibilityLabel = accessibilityLabel
        button.translatesAutoresizingMaskIntoConstraints = false
    }

    private func configureCaptureSession() {
        let discovery = AVCaptureDevice.DiscoverySession(
            deviceTypes: [.builtInWideAngleCamera, .builtInDualCamera, .builtInTripleCamera],
            mediaType: .video,
            position: cameraPosition
        )

        guard let device = discovery.devices.first ?? AVCaptureDevice.default(for: .video) else {
            finish(with: .failure("No camera device is available."))
            return
        }
        captureDevice = device

        let preview = AVCaptureVideoPreviewLayer(session: session)
        preview.videoGravity = .resizeAspectFill
        preview.frame = view.bounds
        view.layer.insertSublayer(preview, at: 0)
        previewLayer = preview
        torchButton.isHidden = !(device.hasTorch && device.isTorchAvailable)

        sessionQueue.async { [weak self] in
            self?.startConfiguredSession(with: device)
        }
    }

    private func startConfiguredSession(with device: AVCaptureDevice) {
        session.beginConfiguration()

        if let errorMessage = attachSessionIO(device: device) {
            session.commitConfiguration()
            DispatchQueue.main.async { [weak self] in
                self?.finish(with: .failure(errorMessage))
            }
            return
        }

        session.commitConfiguration()
        session.startRunning()

        DispatchQueue.main.async { [weak self] in
            self?.updatePreviewOrientation()
        }
    }

    private func attachSessionIO(device: AVCaptureDevice) -> String? {
        do {
            let input = try AVCaptureDeviceInput(device: device)
            guard session.canAddInput(input) else {
                return "Unable to attach camera input to capture session."
            }
            session.addInput(input)
        } catch {
            return "Failed to initialize camera: \(error.localizedDescription)"
        }

        let metadataOutput = AVCaptureMetadataOutput()
        guard session.canAddOutput(metadataOutput) else {
            return "Unable to attach barcode metadata output."
        }
        session.addOutput(metadataOutput)
        metadataOutput.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)

        let desiredTypes = BarcodeFormatMapper.avMetadataTypes(from: requestedFormats)
        let availableTypes = Set(metadataOutput.availableMetadataObjectTypes)
        metadataOutput.metadataObjectTypes = desiredTypes.filter { availableTypes.contains($0) }
        return nil
    }

    @objc private func handleCancel() {
        finish(with: .cancelled)
    }

    @objc private func handleToggleTorch() {
        guard let device = captureDevice, device.hasTorch, device.isTorchAvailable else { return }
        let nextState = !isTorchEnabled
        do {
            try device.lockForConfiguration()
            device.torchMode = nextState ? .on : .off
            device.unlockForConfiguration()
            isTorchEnabled = nextState
            let symbol = nextState ? "flashlight.on.fill" : "flashlight.off.fill"
            let config = UIImage.SymbolConfiguration(pointSize: 18, weight: .semibold)
            torchButton.setImage(UIImage(systemName: symbol, withConfiguration: config), for: .normal)
            torchButton.tintColor = nextState ? .systemYellow : .white
        } catch {
            // Ignore transient torch configuration errors inside live scanner UI.
        }
    }

    private func stopSessionAndTorch() {
        if let device = captureDevice, device.hasTorch, device.torchMode != .off {
            do {
                try device.lockForConfiguration()
                device.torchMode = .off
                device.unlockForConfiguration()
            } catch {
                // Best-effort torch cleanup.
            }
        }
        sessionQueue.async { [weak self] in
            guard let self = self else { return }
            if self.session.isRunning {
                self.session.stopRunning()
            }
        }
    }

    fileprivate func finish(with outcome: BarcodeScannerOutcome) {
        guard !hasDeliveredResult else { return }
        hasDeliveredResult = true
        stopSessionAndTorch()

        if presentingViewController != nil {
            dismiss(animated: true) { [completion] in
                completion(outcome)
            }
        } else {
            completion(outcome)
        }
    }
}

extension BarcodeScannerViewController {
    fileprivate func updateOverlayPath() {
        let bounds = view.bounds
        let side = min(bounds.width, bounds.height) * 0.68
        let rect = CGRect(
            x: (bounds.width - side) / 2.0,
            y: (bounds.height - side) / 2.0,
            width: side,
            height: side
        )

        let fullPath = UIBezierPath(rect: bounds)
        fullPath.append(UIBezierPath(roundedRect: rect, cornerRadius: 18))
        overlayLayer.path = fullPath.cgPath

        let cornerLength: CGFloat = 28
        let reticle = UIBezierPath()

        reticle.move(to: CGPoint(x: rect.minX, y: rect.minY + cornerLength))
        reticle.addLine(to: CGPoint(x: rect.minX, y: rect.minY))
        reticle.addLine(to: CGPoint(x: rect.minX + cornerLength, y: rect.minY))

        reticle.move(to: CGPoint(x: rect.maxX - cornerLength, y: rect.minY))
        reticle.addLine(to: CGPoint(x: rect.maxX, y: rect.minY))
        reticle.addLine(to: CGPoint(x: rect.maxX, y: rect.minY + cornerLength))

        reticle.move(to: CGPoint(x: rect.maxX, y: rect.maxY - cornerLength))
        reticle.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        reticle.addLine(to: CGPoint(x: rect.maxX - cornerLength, y: rect.maxY))

        reticle.move(to: CGPoint(x: rect.minX + cornerLength, y: rect.maxY))
        reticle.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
        reticle.addLine(to: CGPoint(x: rect.minX, y: rect.maxY - cornerLength))

        reticleLayer.path = reticle.cgPath
    }

    fileprivate func updatePreviewOrientation() {
        guard let connection = previewLayer?.connection else { return }
        let orientation = view.window?.windowScene?.interfaceOrientation ?? .portrait

        if #available(iOS 17.0, *) {
            applyRotationAngle(for: orientation, on: connection)
        } else if connection.isVideoOrientationSupported {
            applyLegacyOrientation(for: orientation, on: connection)
        }
    }

    @available(iOS 17.0, *)
    private func applyRotationAngle(
        for orientation: UIInterfaceOrientation,
        on connection: AVCaptureConnection
    ) {
        let angle: CGFloat
        switch orientation {
        case .landscapeLeft:
            angle = 180
        case .landscapeRight:
            angle = 0
        case .portraitUpsideDown:
            angle = 270
        default:
            angle = 90
        }
        if connection.isVideoRotationAngleSupported(angle) {
            connection.videoRotationAngle = angle
        }
    }

    private func applyLegacyOrientation(
        for orientation: UIInterfaceOrientation,
        on connection: AVCaptureConnection
    ) {
        switch orientation {
        case .landscapeLeft:
            connection.videoOrientation = .landscapeLeft
        case .landscapeRight:
            connection.videoOrientation = .landscapeRight
        case .portraitUpsideDown:
            connection.videoOrientation = .portraitUpsideDown
        default:
            connection.videoOrientation = .portrait
        }
    }
}

extension BarcodeScannerViewController: AVCaptureMetadataOutputObjectsDelegate {
    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !hasDeliveredResult else { return }

        var results: [[String: Any]] = []
        for metadata in metadataObjects {
            guard let readable = metadata as? AVMetadataMachineReadableCodeObject,
                  let rawValue = readable.stringValue else {
                continue
            }

            let format = BarcodeFormatMapper.formatName(
                from: readable.type,
                rawValue: rawValue,
                requestedFormats: requestedFormats
            )
            let normalizedValue = BarcodeFormatMapper.normalizedValue(rawValue: rawValue, format: format)

            var entry: [String: Any] = [
                "rawValue": normalizedValue,
                "displayValue": normalizedValue,
                "format": format
            ]

            if let transformed = previewLayer?.transformedMetadataObject(for: readable)
                as? AVMetadataMachineReadableCodeObject,
               !transformed.corners.isEmpty {
                entry["cornerPoints"] = transformed.corners.map { [Double($0.x), Double($0.y)] }
            }

            results.append(entry)
        }

        guard !results.isEmpty else { return }

        let feedback = UIImpactFeedbackGenerator(style: .medium)
        feedback.impactOccurred()
        finish(with: .success(results))
    }
}
