import type { PermissionState, PluginListenerHandle } from '@capacitor/core';

/**
 * Plugin options read from `plugins.BarcodeScanner` in your Capacitor config.
 */
export interface BarcodeScannerConfig {
  /**
   * Compile in the inline GPU-to-canvas scanner (`BarcodeScannerSurface`, built on Native Surface).
   * Disabled by default. Run `npx cap sync` and rebuild the native app after changing it.
   * With Swift Package Manager and Gradle the sync hook adds the native code. CocoaPods also needs the `NativeSurface` subspec (see the README).
   * @default false
   */
  nativeSurface?: boolean;
}

/**
 * Supported 1D and 2D barcode formats across iOS (AVFoundation / Vision), Android (Google ML Kit), and Web (BarcodeDetector).
 */
export enum BarcodeFormat {
  /**
   * Aztec 2D barcode format.
   */
  AZTEC = 'AZTEC',

  /**
   * Codabar 1D barcode format.
   */
  CODABAR = 'CODABAR',

  /**
   * Code 39 1D barcode format.
   */
  CODE_39 = 'CODE_39',

  /**
   * Code 93 1D barcode format.
   */
  CODE_93 = 'CODE_93',

  /**
   * Code 128 1D barcode format.
   */
  CODE_128 = 'CODE_128',

  /**
   * Data Matrix 2D barcode format.
   */
  DATA_MATRIX = 'DATA_MATRIX',

  /**
   * EAN-8 1D barcode format.
   */
  EAN_8 = 'EAN_8',

  /**
   * EAN-13 1D barcode format.
   */
  EAN_13 = 'EAN_13',

  /**
   * Interleaved 2 of 5 (ITF) 1D barcode format.
   */
  ITF = 'ITF',

  /**
   * PDF417 2D stacked barcode format.
   */
  PDF_417 = 'PDF_417',

  /**
   * QR Code 2D barcode format.
   */
  QR_CODE = 'QR_CODE',

  /**
   * UPC-A 1D barcode format.
   */
  UPC_A = 'UPC_A',

  /**
   * UPC-E 1D barcode format.
   */
  UPC_E = 'UPC_E',
}

/**
 * Camera lens direction for interactive scanning.
 */
export type LensFacing = 'front' | 'back';

/**
 * A 2D coordinate tuple `[x, y]` representing a corner of a detected barcode.
 */
export type CornerPoint = [number, number];

/**
 * A single detected barcode result.
 */
export interface Barcode {
  /**
   * Raw decoded string value of the barcode.
   */
  rawValue: string;

  /**
   * Human-readable display value of the barcode.
   */
  displayValue: string;

  /**
   * Detected barcode symbology format.
   */
  format: BarcodeFormat;

  /**
   * Optional corner points of the detected barcode bounding polygon as `[x, y]` pairs.
   * Android live scans use streamed frame pixels from the top left, after rotation,
   * front-camera mirroring and center cropping. Cropped points may lie outside the frame.
   * Scale to the displayed canvas size when drawing a CSS overlay.
   */
  cornerPoints?: CornerPoint[];
}

/**
 * Options for the interactive native barcode scanner.
 */
export interface ScanOptions {
  /**
   * Restrict detection to specific barcode formats.
   * When omitted or empty, all supported formats are enabled.
   */
  formats?: BarcodeFormat[];

  /**
   * Preferred camera lens (`'back'` or `'front'`).
   * On Android, Google Play Services Code Scanner always uses the default rear camera.
   *
   * @default 'back'
   */
  lensFacing?: LensFacing;

  /**
   * Enable automatic zoom toward distant barcodes on Android (Google Code Scanner).
   *
   * @default true
   */
  autoZoom?: boolean;
}

/**
 * Result returned by `scan()`.
 */
export interface ScanResult {
  /**
   * List of barcodes detected during the scan session.
   */
  barcodes: Barcode[];
}

/**
 * Options for decoding barcodes from a static image.
 * Provide either `path` or `base64`.
 */
export interface ReadBarcodesFromImageOptions {
  /**
   * Local filesystem path or URI (`file://`, `content://`, or web URL) of the image to scan.
   */
  path?: string;

  /**
   * Base64-encoded image data (with or without a `data:image/...;base64,` prefix).
   */
  base64?: string;

  /**
   * Optional list of barcode formats to detect.
   * When omitted or empty, all supported formats are enabled.
   */
  formats?: BarcodeFormat[];
}

/**
 * Result returned by `readBarcodesFromImage()`.
 */
export interface ReadBarcodesFromImageResult {
  /**
   * List of barcodes decoded from the image.
   */
  barcodes: Barcode[];
}

/**
 * Result returned by `isSupported()`.
 */
export interface IsSupportedResult {
  /**
   * Whether barcode scanning is supported on the current device or browser.
   */
  supported: boolean;
}

/**
 * Result returned by `isTorchAvailable()`.
 */
export interface IsTorchAvailableResult {
  /**
   * Whether the device has an available camera flash / torch.
   */
  available: boolean;
}

/**
 * Camera permission status for the barcode scanner.
 */
export interface PermissionStatus {
  /**
   * Current camera permission state (`'prompt'`, `'prompt-with-rationale'`, `'granted'`, or `'denied'`).
   */
  camera: PermissionState;
}

/**
 * Payload emitted by the `'barcodeScanned'` event when scanning via `BarcodeScannerSurface`.
 */
export interface BarcodeScannedEvent {
  /**
   * Identifier of the `BarcodeScannerSurface` instance that detected the barcode(s).
   */
  surfaceId: string;

  /**
   * Primary detected barcode (first entry in `barcodes`).
   */
  barcode: Barcode;

  /**
   * All barcodes detected in the frame.
   */
  barcodes: Barcode[];
}

/**
 * Plugin version payload.
 */
export interface PluginVersionResult {
  /**
   * Version identifier returned by the platform implementation.
   */
  version: string;
}

/**
 * Native barcode and QR code scanner plugin for Capacitor 9.
 */
export interface BarcodeScannerPlugin {
  /**
   * Open a full-screen native camera scanner UI (with torch toggle and cancel button)
   * and resolve with the detected barcode(s).
   *
   * On iOS this uses `AVCaptureSession` + `AVCaptureMetadataOutput`.
   * On Android this uses Google Play Services Code Scanner (`GmsBarcodeScanning`).
   */
  scan(options?: ScanOptions): Promise<ScanResult>;

  /**
   * Decode barcodes from a local image file path or base64-encoded image string.
   *
   * On iOS this uses Apple Vision (`VNDetectBarcodesRequest`).
   * On Android this uses Google ML Kit (`BarcodeScanning`).
   * On Web this uses the browser `BarcodeDetector` API where available.
   */
  readBarcodesFromImage(options: ReadBarcodesFromImageOptions): Promise<ReadBarcodesFromImageResult>;

  /**
   * Check whether barcode scanning is supported on the current device or browser.
   */
  isSupported(): Promise<IsSupportedResult>;

  /**
   * Check whether the device has a controllable camera torch / flashlight.
   */
  isTorchAvailable(): Promise<IsTorchAvailableResult>;

  /**
   * Turn on the device camera torch / flashlight.
   */
  enableTorch(): Promise<void>;

  /**
   * Turn off the device camera torch / flashlight.
   */
  disableTorch(): Promise<void>;

  /**
   * Toggle the device camera torch / flashlight between on and off.
   */
  toggleTorch(): Promise<void>;

  /**
   * Check the current camera permission state.
   */
  checkPermissions(): Promise<PermissionStatus>;

  /**
   * Request camera permission from the user.
   */
  requestPermissions(): Promise<PermissionStatus>;

  /**
   * Open the application settings page so the user can manually grant permissions.
   */
  openSettings(): Promise<void>;

  /**
   * Returns the platform implementation version marker.
   */
  getPluginVersion(): Promise<PluginVersionResult>;

  /**
   * Listen for live barcodes detected by an active `BarcodeScannerSurface` (`producer: 'barcode-scanner'`).
   *
   * `BarcodeScannerSurface` defaults to `useWorker: false`, so you can reuse the canvas after `stop()`.
   * Android keeps the encoder size fixed for the session. With `autoResize: true`, the main thread
   * resizes the canvas bitmap to match its CSS size. If the aspect ratio changes, the preview can
   * stretch until the next config packet. Set `autoResize: false` on Android and apply `object-fit: cover`
   * to the canvas to crop the preview without stretching it.
   * With `useWorker: true`, restarting after `stop()` requires a new canvas and a new `BarcodeScannerSurface` instance.
   */
  addListener(
    eventName: 'barcodeScanned',
    listenerFunc: (event: BarcodeScannedEvent) => void,
  ): Promise<PluginListenerHandle>;

  /**
   * Remove all listeners attached to this plugin.
   */
  removeAllListeners(): Promise<void>;
}
