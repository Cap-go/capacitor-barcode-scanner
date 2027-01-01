# @capgo/capacitor-barcode-scanner

<a href="https://capgo.app/?ref=plugin_barcode_scanner"><img src="https://capgo.app/readme-banner.svg?repo=Cap-go/capacitor-barcode-scanner" alt="Capgo - Build Capacitor apps with AI, ship updates instantly" /></a>

<div align="center">
  <p><b>Capgo</b>: push fixes to your Capacitor users in minutes, build signed iOS and Android apps without a Mac, and roll back in one click.</p>
  <h2><a href="https://capgo.app/register/?ref=plugin_barcode_scanner">➡️ Get started for free</a></h2>
  <p>14-day free trial</p>
</div>

> 🤖 **Building with an AI coding agent?** Install [Capgo skills](https://capgo.app/skills/?ref=plugin_barcode_scanner) so Claude Code, Codex, Cursor, Copilot, or Gemini CLI know how to install and use `@capgo/capacitor-barcode-scanner` in your Capacitor app: `npx skills add Cap-go/capgo-skills`. Then ask your agent: *"Add @capgo/capacitor-barcode-scanner to my Capacitor app and wire it up."* [Agent setup guides](https://capgo.app/agents/?ref=plugin_barcode_scanner) · [Hosted MCP](https://capgo.app/docs/ai/mcp/?ref=plugin_barcode_scanner)

Capacitor 9 plugin for fast native barcode and QR code scanning on iOS and Android using Apple Vision, AVFoundation, and Google ML Kit (16 KB page-size compatible).

## Built and maintained with AI

We build, improve and fix our plugins with heavy use of AI, so issues usually get fixed in under a day and pull requests get feedback the same day. A human still reviews, tests and merges 50+ pull requests daily.

- Most plugin issues get a fix pull request the same day, often within a couple of hours, and are usually resolved in one to two days.
- Every pull request goes through our AI review system, usually within minutes.
- Our AI pre-checks tests, code review, conventions and security, then a human reviews, tests and merges.
- A human, Martin, reviews, tests and merges 50+ pull requests every day.
- In the last 90 days, 95% of plugin issues were resolved.

[Learn more about how we build with AI](https://capgo.app/docs/plugins/ai-engineering/)

## Features

- **Inline GPU-to-Canvas live scanner (`BarcodeScannerSurface`)** — powered by `@capgo/capacitor-native-surface` (`producer: 'barcode-scanner'`). Streams live camera frames straight into any DOM `<canvas>` with full CSS styling (`border-radius`, custom HTML reticles, scrolling, modals on top — no transparent WebView hack) while native Apple Vision (iOS) or Google ML Kit (Android) decodes barcodes and emits `barcodeScanned` events.
- **Native full-screen camera scanner (`scan()`)** — `AVCaptureSession` + `AVCaptureMetadataOutput` on iOS (with viewfinder reticle, torch toggle, front/back lens selection, and cancel button) and Google Play Services Code Scanner (`GmsBarcodeScanning`) on Android with auto-zoom and torch control.
- **Static image decoding (`readBarcodesFromImage()`)** — decodes barcodes from local file paths, `file://` / `content://` URIs, or base64 image payloads using Apple Vision (`VNDetectBarcodesRequest`) on iOS, Google ML Kit (`BarcodeScanning`) on Android, and the browser `BarcodeDetector` API on Web.
- **16 KB page-size ready on Android** — ships with `com.google.mlkit:barcode-scanning:17.3.0` and `com.google.android.gms:play-services-code-scanner:16.1.0`.
- **13 standard 1D & 2D symbologies** — `AZTEC`, `CODABAR`, `CODE_39`, `CODE_93`, `CODE_128`, `DATA_MATRIX`, `EAN_8`, `EAN_13`, `ITF`, `PDF_417`, `QR_CODE`, `UPC_A`, and `UPC_E`.
- **Torch, permissions & settings helpers** — `isSupported()`, `isTorchAvailable()`, `enableTorch()`, `disableTorch()`, `toggleTorch()`, `checkPermissions()`, `requestPermissions()`, and `openSettings()`.

## Compatibility

| Plugin version | Capacitor compatibility | Maintained |
| -------------- | ----------------------- | ---------- |
| v9.\*.\*       | v9.\*.\*                | ✅         |

## Install

You can use our AI-Assisted Setup to install the plugin. Add the Capgo skills to your AI tool using the following command:

```bash
npx skills add https://github.com/cap-go/capacitor-skills --skill capacitor-plugins
```

Then use the following prompt:

```text
Use the `capacitor-plugins` skill from `cap-go/capacitor-skills` to install the `@capgo/capacitor-barcode-scanner` plugin in my project.
```

```bash
bun add @capgo/capacitor-barcode-scanner
bunx cap sync
```

To use the inline canvas scanner (`BarcodeScannerSurface`), turn it on in your Capacitor config (see [Inline GPU-to-Canvas live scanner](#inline-gpu-to-canvas-live-scanner-barcodescannersurface)).

## Platform Setup

### iOS

Add the `NSCameraUsageDescription` key to your app's `ios/App/App/Info.plist` so iOS allows camera access during live scanning:

```xml
<key>NSCameraUsageDescription</key>
<string>Camera access is required to scan barcodes and QR codes.</string>
```

Supports both CocoaPods and Swift Package Manager (iOS 16+). No third-party iOS pods or frameworks are required — only Apple's built-in `AVFoundation` and `Vision` frameworks.

### Android

The plugin declares `android.permission.CAMERA` (and optional camera/flash hardware features) in its manifest and pulls in `com.google.mlkit:barcode-scanning:17.3.0` and `com.google.android.gms:play-services-code-scanner:16.1.0`.

*(Optional)* To have Google Play automatically download the Google Code Scanner module when users install your app from the Play Store, add the following inside the `<application>` tag of `android/app/src/main/AndroidManifest.xml`:

```xml
<meta-data
  android:name="com.google.mlkit.vision.DEPENDENCIES"
  android:value="barcode_ui"
/>
```

### Web

- `readBarcodesFromImage()` and `isSupported()` use the browser's native [`BarcodeDetector`](https://developer.mozilla.org/en-US/docs/Web/API/BarcodeDetector) API when available (Chrome/Edge on supported platforms) and throw a clear `unavailable` error on unsupported browsers.
- Interactive camera scanning (`scan()`), torch controls, and `openSettings()` are native-only and throw `unimplemented` on Web.

## Usage

### Inline GPU-to-Canvas live scanner (`BarcodeScannerSurface`)

Turn it on in your Capacitor config, then sync. With Swift Package Manager and Gradle there is nothing else to install or edit: the sync hook adds the native code. CocoaPods needs one extra step, below. Apps using only `scan()` and `readBarcodesFromImage()` leave it off and ship no extra code.

```ts
import type { CapacitorConfig } from '@capacitor/cli';
import type { BarcodeScannerConfig } from '@capgo/capacitor-barcode-scanner';

const config: CapacitorConfig = {
  plugins: {
    BarcodeScanner: {
      nativeSurface: true,
    } satisfies BarcodeScannerConfig,
  },
};

export default config;
```

```sh
npx cap sync
```

- **CocoaPods**: the sync hook only configures Swift Package Manager and Gradle. Install Native Surface in the app, then select this plugin's `NativeSurface` subspec in your app target in `ios/App/Podfile`, next to the generated pods, and sync again:

  ```sh
  npm install @capgo/capacitor-native-surface@^9.1.0
  ```

  ```ruby
  pod 'CapgoCapacitorBarcodeScanner/NativeSurface', :path => '../../node_modules/@capgo/capacitor-barcode-scanner'
  ```

- **Swift Package Manager** with this option on needs `@capacitor/cli` 9.1.1 or later.
- **Upgrading**: Native Surface is now off until you set `nativeSurface: true`. If your app installed `@capgo/capacitor-native-surface` directly, set the option, and remove that dependency or upgrade it to `^9.1.0` (older versions lack the API this plugin calls).

Render the live camera barcode scanner directly inside any `<canvas>` element with custom CSS (`border-radius`, overlays, modals, scrolling) while native Vision (iOS) / ML Kit (Android) emits `barcodeScanned` events:

```typescript
import { Capacitor } from '@capacitor/core';
import { BarcodeFormat, BarcodeScanner, BarcodeScannerSurface } from '@capgo/capacitor-barcode-scanner';

const canvas = document.querySelector<HTMLCanvasElement>('#scanner-canvas')!;

await BarcodeScanner.requestPermissions();

const scanner = new BarcodeScannerSurface(canvas, {
  autoResize: Capacitor.getPlatform() !== 'android',
  formats: [BarcodeFormat.QR_CODE, BarcodeFormat.EAN_13],
  lensFacing: 'back',
  onBarcodeScanned: (event) => {
    console.log('Scanned:', event.barcode.rawValue, event.barcode.format);
  },
});

await scanner.start();

// Control camera and decoding at runtime without restarting the stream
await scanner.setTorch(true);
await scanner.setZoom(2);
await scanner.pauseScanning();
await scanner.resumeScanning();
await scanner.flip();

// Stop and release camera + listener when done
await scanner.stop();
```

Android keeps the encoder size fixed for the session. With `autoResize: true`, the main thread resizes the canvas bitmap to match its CSS size. If the aspect ratio changes, the preview can stretch until the next config packet. Set `autoResize: false` on Android and apply `object-fit: cover` to the canvas to crop the preview without stretching it.

```css
#scanner-canvas {
  object-fit: cover;
}
```

By default you can restart the scanner on the same canvas. With `useWorker: true`, create a new canvas and scanner after stopping because OffscreenCanvas transfer is permanent.

### Interactive camera scan

```typescript
import { BarcodeFormat, BarcodeScanner } from '@capgo/capacitor-barcode-scanner';

export async function scanQrCode() {
  const { supported } = await BarcodeScanner.isSupported();
  if (!supported) {
    throw new Error('Barcode scanning is not supported on this device.');
  }

  const permissions = await BarcodeScanner.requestPermissions();
  if (permissions.camera !== 'granted') {
    await BarcodeScanner.openSettings();
    return;
  }

  const { barcodes } = await BarcodeScanner.scan({
    formats: [BarcodeFormat.QR_CODE, BarcodeFormat.EAN_13],
    lensFacing: 'back',
  });

  console.log('Scanned barcodes:', barcodes);
}
```

### Decode barcodes from an image

```typescript
import { BarcodeFormat, BarcodeScanner } from '@capgo/capacitor-barcode-scanner';

// From a local file path or URI
const fromFile = await BarcodeScanner.readBarcodesFromImage({
  path: 'file:///path/to/ticket.png',
  formats: [BarcodeFormat.QR_CODE],
});

// Or from a base64 payload (with or without data URL prefix)
const fromBase64 = await BarcodeScanner.readBarcodesFromImage({
  base64: 'data:image/png;base64,iVBORw0KGgo...',
});
```

### Torch control

```typescript
import { BarcodeScanner } from '@capgo/capacitor-barcode-scanner';

const { available } = await BarcodeScanner.isTorchAvailable();
if (available) {
  await BarcodeScanner.enableTorch();
  // ...
  await BarcodeScanner.disableTorch();
  // or toggle:
  await BarcodeScanner.toggleTorch();
}
```

## Migrating from `@capacitor-mlkit/barcode-scanning`

`@capgo/capacitor-barcode-scanner` provides a familiar API surface for Capacitor 9 with zero third-party iOS dependencies (pure Apple `AVFoundation` + `Vision`) and 16 KB page-size compatible ML Kit on Android:

1. **Swap the package:**

```bash
bun remove @capacitor-mlkit/barcode-scanning
bun add @capgo/capacitor-barcode-scanner
bunx cap sync
```

2. **Update imports:**

```diff
-import { BarcodeFormat, BarcodeScanner } from '@capacitor-mlkit/barcode-scanning';
+import { BarcodeFormat, BarcodeScanner } from '@capgo/capacitor-barcode-scanner';
```

3. **Key API differences:**
   - **Format enum names** use uppercase `SCREAMING_SNAKE_CASE` values: `BarcodeFormat.QR_CODE`, `BarcodeFormat.EAN_13`, `BarcodeFormat.CODE_128`, `BarcodeFormat.PDF_417`, `BarcodeFormat.DATA_MATRIX`, etc. (instead of PascalCase `BarcodeFormat.QrCode`).
   - **`lensFacing`** accepts `'back' | 'front'` directly (defaults to `'back'`).
   - **`readBarcodesFromImage()`** accepts either `path` or `base64` (plus optional `formats`).
   - **Torch & settings methods** (`isTorchAvailable()`, `enableTorch()`, `disableTorch()`, `toggleTorch()`, `checkPermissions()`, `requestPermissions()`, `openSettings()`, `isSupported()`) match directly.
   - **iOS**: No CocoaPods ML Kit binary download is needed; Apple `AVFoundation` and `Vision` are used natively. Keep `NSCameraUsageDescription` in `Info.plist`.

## Example App

The `example-app/` folder is linked via `file:..` and provides a Capacitor 9 app to validate all plugin methods on iOS, Android, and Web.

<!-- capgo-related-plugins:start -->
## Related Capgo Plugins

### Need more features? Full-suite Capgo plugins

This plugin is a focused, lightweight package. If you need a broader native feature set in one plugin:

- [`@capgo/camera-preview`](https://github.com/Cap-go/capacitor-camera-preview) ([docs](https://capgo.app/docs/plugins/camera-preview/)) — Need more than Native QR & barcode scanning (Apple Vision / AVFoundation on iOS, Google ML Kit on Android) and torch toggle? `@capgo/camera-preview` includes this plus Live custom HTML-overlay camera preview, photo & video recording, manual exposure/focus/white balance/zoom, multi-camera switching, grid overlays, and aspect ratio control.

### Complementary Capgo plugins

- [`@capgo/capacitor-zebra-datawedge`](https://github.com/Cap-go/capacitor-zebra-datawedge) ([docs](https://capgo.app/docs/plugins/zebra-datawedge/)) — Use `capacitor-barcode-scanner` for camera-based scanning on consumer phones, or `capacitor-zebra-datawedge` for built-in hardware laser/imager & RFID scanners on Zebra Android devices.
- [`@capgo/capacitor-flash`](https://github.com/Cap-go/capacitor-flash) ([docs](https://capgo.app/docs/plugins/flash/)) — `capacitor-barcode-scanner` includes torch toggle during scanning; use `capacitor-flash` for standalone flashlight control with iOS intensity adjustment.
<!-- capgo-related-plugins:end -->

## API

<docgen-index>

* [`scan(...)`](#scan)
* [`readBarcodesFromImage(...)`](#readbarcodesfromimage)
* [`isSupported()`](#issupported)
* [`isTorchAvailable()`](#istorchavailable)
* [`enableTorch()`](#enabletorch)
* [`disableTorch()`](#disabletorch)
* [`toggleTorch()`](#toggletorch)
* [`checkPermissions()`](#checkpermissions)
* [`requestPermissions()`](#requestpermissions)
* [`openSettings()`](#opensettings)
* [`getPluginVersion()`](#getpluginversion)
* [`addListener('barcodeScanned', ...)`](#addlistenerbarcodescanned-)
* [`removeAllListeners()`](#removealllisteners)
* [Interfaces](#interfaces)
* [Type Aliases](#type-aliases)
* [Enums](#enums)

</docgen-index>

<docgen-api>
<!--Update the source file JSDoc comments and rerun docgen to update the docs below-->

Native barcode and QR code scanner plugin for Capacitor 9.

### scan(...)

```typescript
scan(options?: ScanOptions | undefined) => Promise<ScanResult>
```

Open a full-screen native camera scanner UI (with torch toggle and cancel button)
and resolve with the detected barcode(s).

On iOS this uses `AVCaptureSession` + `AVCaptureMetadataOutput`.
On Android this uses Google Play Services Code Scanner (`GmsBarcodeScanning`).

| Param         | Type                                                |
| ------------- | --------------------------------------------------- |
| **`options`** | <code><a href="#scanoptions">ScanOptions</a></code> |

**Returns:** <code>Promise&lt;<a href="#scanresult">ScanResult</a>&gt;</code>

--------------------


### readBarcodesFromImage(...)

```typescript
readBarcodesFromImage(options: ReadBarcodesFromImageOptions) => Promise<ReadBarcodesFromImageResult>
```

Decode barcodes from a local image file path or base64-encoded image string.

On iOS this uses Apple Vision (`VNDetectBarcodesRequest`).
On Android this uses Google ML Kit (`BarcodeScanning`).
On Web this uses the browser `BarcodeDetector` API where available.

| Param         | Type                                                                                  |
| ------------- | ------------------------------------------------------------------------------------- |
| **`options`** | <code><a href="#readbarcodesfromimageoptions">ReadBarcodesFromImageOptions</a></code> |

**Returns:** <code>Promise&lt;<a href="#readbarcodesfromimageresult">ReadBarcodesFromImageResult</a>&gt;</code>

--------------------


### isSupported()

```typescript
isSupported() => Promise<IsSupportedResult>
```

Check whether barcode scanning is supported on the current device or browser.

**Returns:** <code>Promise&lt;<a href="#issupportedresult">IsSupportedResult</a>&gt;</code>

--------------------


### isTorchAvailable()

```typescript
isTorchAvailable() => Promise<IsTorchAvailableResult>
```

Check whether the device has a controllable camera torch / flashlight.

**Returns:** <code>Promise&lt;<a href="#istorchavailableresult">IsTorchAvailableResult</a>&gt;</code>

--------------------


### enableTorch()

```typescript
enableTorch() => Promise<void>
```

Turn on the device camera torch / flashlight.

--------------------


### disableTorch()

```typescript
disableTorch() => Promise<void>
```

Turn off the device camera torch / flashlight.

--------------------


### toggleTorch()

```typescript
toggleTorch() => Promise<void>
```

Toggle the device camera torch / flashlight between on and off.

--------------------


### checkPermissions()

```typescript
checkPermissions() => Promise<PermissionStatus>
```

Check the current camera permission state.

**Returns:** <code>Promise&lt;<a href="#permissionstatus">PermissionStatus</a>&gt;</code>

--------------------


### requestPermissions()

```typescript
requestPermissions() => Promise<PermissionStatus>
```

Request camera permission from the user.

**Returns:** <code>Promise&lt;<a href="#permissionstatus">PermissionStatus</a>&gt;</code>

--------------------


### openSettings()

```typescript
openSettings() => Promise<void>
```

Open the application settings page so the user can manually grant permissions.

--------------------


### getPluginVersion()

```typescript
getPluginVersion() => Promise<PluginVersionResult>
```

Returns the platform implementation version marker.

**Returns:** <code>Promise&lt;<a href="#pluginversionresult">PluginVersionResult</a>&gt;</code>

--------------------


### addListener('barcodeScanned', ...)

```typescript
addListener(eventName: 'barcodeScanned', listenerFunc: (event: BarcodeScannedEvent) => void) => Promise<PluginListenerHandle>
```

Listen for live barcodes detected by an active `BarcodeScannerSurface` (`producer: 'barcode-scanner'`).

`BarcodeScannerSurface` defaults to `useWorker: false`, so you can reuse the canvas after `stop()`.
Android keeps the encoder size fixed for the session. With `autoResize: true`, the main thread
resizes the canvas bitmap to match its CSS size. If the aspect ratio changes, the preview can
stretch until the next config packet. Set `autoResize: false` on Android and apply `object-fit: cover`
to the canvas to crop the preview without stretching it.
With `useWorker: true`, restarting after `stop()` requires a new canvas and a new `BarcodeScannerSurface` instance.

| Param              | Type                                                                                    |
| ------------------ | --------------------------------------------------------------------------------------- |
| **`eventName`**    | <code>'barcodeScanned'</code>                                                           |
| **`listenerFunc`** | <code>(event: <a href="#barcodescannedevent">BarcodeScannedEvent</a>) =&gt; void</code> |

**Returns:** <code>Promise&lt;<a href="#pluginlistenerhandle">PluginListenerHandle</a>&gt;</code>

--------------------


### removeAllListeners()

```typescript
removeAllListeners() => Promise<void>
```

Remove all listeners attached to this plugin.

--------------------


### Interfaces


#### ScanResult

Result returned by `scan()`.

| Prop           | Type                   | Description                                        |
| -------------- | ---------------------- | -------------------------------------------------- |
| **`barcodes`** | <code>Barcode[]</code> | List of barcodes detected during the scan session. |


#### Barcode

A single detected barcode result.

| Prop               | Type                                                    | Description                                                                                                                                                                                                                                                                                                             |
| ------------------ | ------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **`rawValue`**     | <code>string</code>                                     | Raw decoded string value of the barcode.                                                                                                                                                                                                                                                                                |
| **`displayValue`** | <code>string</code>                                     | Human-readable display value of the barcode.                                                                                                                                                                                                                                                                            |
| **`format`**       | <code><a href="#barcodeformat">BarcodeFormat</a></code> | Detected barcode symbology format.                                                                                                                                                                                                                                                                                      |
| **`cornerPoints`** | <code>CornerPoint[]</code>                              | Optional corner points of the detected barcode bounding polygon as `[x, y]` pairs. Android live scans use streamed frame pixels from the top left, after rotation, front-camera mirroring and center cropping. Cropped points may lie outside the frame. Scale to the displayed canvas size when drawing a CSS overlay. |


#### ScanOptions

Options for the interactive native barcode scanner.

| Prop             | Type                                              | Description                                                                                                                       | Default             |
| ---------------- | ------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------- | ------------------- |
| **`formats`**    | <code>BarcodeFormat[]</code>                      | Restrict detection to specific barcode formats. When omitted or empty, all supported formats are enabled.                         |                     |
| **`lensFacing`** | <code><a href="#lensfacing">LensFacing</a></code> | Preferred camera lens (`'back'` or `'front'`). On Android, Google Play Services Code Scanner always uses the default rear camera. | <code>'back'</code> |
| **`autoZoom`**   | <code>boolean</code>                              | Enable automatic zoom toward distant barcodes on Android (Google Code Scanner).                                                   | <code>true</code>   |


#### ReadBarcodesFromImageResult

Result returned by `readBarcodesFromImage()`.

| Prop           | Type                   | Description                              |
| -------------- | ---------------------- | ---------------------------------------- |
| **`barcodes`** | <code>Barcode[]</code> | List of barcodes decoded from the image. |


#### ReadBarcodesFromImageOptions

Options for decoding barcodes from a static image.
Provide either `path` or `base64`.

| Prop          | Type                         | Description                                                                                           |
| ------------- | ---------------------------- | ----------------------------------------------------------------------------------------------------- |
| **`path`**    | <code>string</code>          | Local filesystem path or URI (`file://`, `content://`, or web URL) of the image to scan.              |
| **`base64`**  | <code>string</code>          | Base64-encoded image data (with or without a `data:image/...;base64,` prefix).                        |
| **`formats`** | <code>BarcodeFormat[]</code> | Optional list of barcode formats to detect. When omitted or empty, all supported formats are enabled. |


#### IsSupportedResult

Result returned by `isSupported()`.

| Prop            | Type                 | Description                                                             |
| --------------- | -------------------- | ----------------------------------------------------------------------- |
| **`supported`** | <code>boolean</code> | Whether barcode scanning is supported on the current device or browser. |


#### IsTorchAvailableResult

Result returned by `isTorchAvailable()`.

| Prop            | Type                 | Description                                               |
| --------------- | -------------------- | --------------------------------------------------------- |
| **`available`** | <code>boolean</code> | Whether the device has an available camera flash / torch. |


#### PermissionStatus

Camera permission status for the barcode scanner.

| Prop         | Type                                                        | Description                                                                                          |
| ------------ | ----------------------------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| **`camera`** | <code><a href="#permissionstate">PermissionState</a></code> | Current camera permission state (`'prompt'`, `'prompt-with-rationale'`, `'granted'`, or `'denied'`). |


#### PluginVersionResult

Plugin version payload.

| Prop          | Type                | Description                                                 |
| ------------- | ------------------- | ----------------------------------------------------------- |
| **`version`** | <code>string</code> | Version identifier returned by the platform implementation. |


#### PluginListenerHandle

| Prop         | Type                                      |
| ------------ | ----------------------------------------- |
| **`remove`** | <code>() =&gt; Promise&lt;void&gt;</code> |


#### BarcodeScannedEvent

Payload emitted by the `'barcodeScanned'` event when scanning via `BarcodeScannerSurface`.

| Prop            | Type                                        | Description                                                                      |
| --------------- | ------------------------------------------- | -------------------------------------------------------------------------------- |
| **`surfaceId`** | <code>string</code>                         | Identifier of the `BarcodeScannerSurface` instance that detected the barcode(s). |
| **`barcode`**   | <code><a href="#barcode">Barcode</a></code> | Primary detected barcode (first entry in `barcodes`).                            |
| **`barcodes`**  | <code>Barcode[]</code>                      | All barcodes detected in the frame.                                              |


### Type Aliases


#### CornerPoint

A 2D coordinate tuple `[x, y]` representing a corner of a detected barcode.

<code>[number, number]</code>


#### LensFacing

Camera lens direction for interactive scanning.

<code>'front' | 'back'</code>


#### PermissionState

<code>'prompt' | 'prompt-with-rationale' | 'granted' | 'denied'</code>


### Enums


#### BarcodeFormat

| Members           | Value                      | Description                                 |
| ----------------- | -------------------------- | ------------------------------------------- |
| **`AZTEC`**       | <code>'AZTEC'</code>       | Aztec 2D barcode format.                    |
| **`CODABAR`**     | <code>'CODABAR'</code>     | Codabar 1D barcode format.                  |
| **`CODE_39`**     | <code>'CODE_39'</code>     | Code 39 1D barcode format.                  |
| **`CODE_93`**     | <code>'CODE_93'</code>     | Code 93 1D barcode format.                  |
| **`CODE_128`**    | <code>'CODE_128'</code>    | Code 128 1D barcode format.                 |
| **`DATA_MATRIX`** | <code>'DATA_MATRIX'</code> | Data Matrix 2D barcode format.              |
| **`EAN_8`**       | <code>'EAN_8'</code>       | EAN-8 1D barcode format.                    |
| **`EAN_13`**      | <code>'EAN_13'</code>      | EAN-13 1D barcode format.                   |
| **`ITF`**         | <code>'ITF'</code>         | Interleaved 2 of 5 (ITF) 1D barcode format. |
| **`PDF_417`**     | <code>'PDF_417'</code>     | PDF417 2D stacked barcode format.           |
| **`QR_CODE`**     | <code>'QR_CODE'</code>     | QR Code 2D barcode format.                  |
| **`UPC_A`**       | <code>'UPC_A'</code>       | UPC-A 1D barcode format.                    |
| **`UPC_E`**       | <code>'UPC_E'</code>       | UPC-E 1D barcode format.                    |

</docgen-api>
