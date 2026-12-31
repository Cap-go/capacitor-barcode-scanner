import { registerPlugin, type PluginListenerHandle } from '@capacitor/core';
import type { NativeSurfaceClient, SendSurfaceCommandResult, SurfaceTelemetry } from '@capgo/capacitor-native-surface';

import type { BarcodeFormat, BarcodeScannedEvent, BarcodeScannerPlugin, LensFacing } from './definitions';

const BarcodeScanner = registerPlugin<BarcodeScannerPlugin>('BarcodeScanner', {
  web: () => import('./web').then((m) => new m.BarcodeScannerWeb()),
});

export { BarcodeScanner };

/**
 * Configuration options for `BarcodeScannerSurface`.
 */
export interface BarcodeScannerSurfaceOptions {
  /**
   * Optional unique surface identifier. Generated automatically if omitted.
   */
  surfaceId?: string;

  /**
   * Restrict detection to specific barcode formats.
   * When omitted or empty, all supported formats are enabled.
   */
  formats?: BarcodeFormat[];

  /**
   * Preferred camera lens (`'back'` or `'front'`).
   *
   * @default 'back'
   */
  lensFacing?: LensFacing;

  /**
   * Enable the camera torch when scanning starts.
   *
   * @default false
   */
  torch?: boolean;

  /**
   * Initial camera zoom factor (`1.0` = no zoom).
   *
   * @default 1
   */
  zoom?: number;

  /**
   * Minimum interval in milliseconds between native barcode detection passes.
   *
   * @default 150
   */
  scanIntervalMs?: number;

  /**
   * Start the camera feed with barcode decoding paused.
   *
   * @default false
   */
  paused?: boolean;

  /**
   * Explicit logical output width in physical pixels.
   */
  width?: number;

  /**
   * Explicit logical output height in physical pixels.
   */
  height?: number;

  /**
   * Target camera stream frames per second.
   *
   * @default 30
   */
  fps?: number;

  /**
   * Hardware H.264 target bitrate in bits/sec.
   *
   * @default 8000000
   */
  bitrate?: number;

  /**
   * Prefer running WebSocket + WebCodecs + WebGL2 inside an OffscreenCanvas Worker.
   *
   * Worker mode requires a fresh canvas and scanner after stop().
   * @default false
   */
  useWorker?: boolean;

  /**
   * Forward pointer/pinch events on the canvas back to the native producer.
   *
   * @default true
   */
  forwardInput?: boolean;

  /**
   * Request a stream resize when the canvas CSS size changes.
   * Android keeps the encoder size fixed for the session. With `autoResize: true`, the main thread
   * resizes the canvas bitmap to match its CSS size. If the aspect ratio changes, the preview can
   * stretch until the next config packet. Set `autoResize: false` on Android and apply `object-fit: cover`
   * to the canvas to crop the preview without stretching it.
   *
   * @default true
   */
  autoResize?: boolean;

  /**
   * Convenience callback invoked whenever this surface emits a `'barcodeScanned'` event.
   */
  onBarcodeScanned?: (event: BarcodeScannedEvent) => void;

  /**
   * Called ~2x/sec with live FPS and encode/decode telemetry.
   */
  onTelemetry?: (stats: SurfaceTelemetry) => void;

  /**
   * Called on unrecoverable transport or decoder error.
   */
  onError?: (error: Error) => void;
}

/**
 * Inline Mode A GPU-to-Canvas live barcode scanner powered by `@capgo/capacitor-native-surface`.
 *
 * Streams live native camera frames directly into any DOM `<canvas>` (supporting CSS `border-radius`,
 * HTML reticles, scrolling containers, and overlays above the camera with no transparent WebView hacks)
 * while Apple Vision (iOS) or Google ML Kit (Android) scans barcodes and emits `'barcodeScanned'` events.
 */
export class BarcodeScannerSurface {
  public readonly surfaceId: string;
  private readonly canvas: HTMLCanvasElement;
  private readonly options: BarcodeScannerSurfaceOptions;

  private client: NativeSurfaceClient | null = null;
  private listenerHandle: PluginListenerHandle | null = null;
  private transition = Promise.resolve();
  private startPromise?: Promise<void>;
  private workerUsed = false;

  constructor(canvas: HTMLCanvasElement, options: BarcodeScannerSurfaceOptions = {}) {
    this.canvas = canvas;
    this.options = options;
    this.surfaceId = options.surfaceId ?? `barcode_${Math.random().toString(36).slice(2, 10)}`;
  }

  /**
   * Start streaming the live camera preview into the `<canvas>` and scanning barcodes.
   */
  public start(): Promise<void> {
    if (this.startPromise) return this.startPromise;
    const start = this.transition.then(() => this.open());
    this.startPromise = start;
    this.transition = start.catch(() => {
      if (this.startPromise === start) this.startPromise = undefined;
    });
    return start;
  }

  private async open(): Promise<void> {
    if (this.workerUsed) throw new Error('Worker mode requires a new canvas and BarcodeScannerSurface after stop().');
    const { NativeSurfaceClient } = await import('@capgo/capacitor-native-surface');

    const producerOptions: Record<string, string> = {
      lensFacing: this.options.lensFacing ?? 'back',
      position: this.options.lensFacing ?? 'back',
    };

    if (this.options.formats && this.options.formats.length > 0) {
      producerOptions.formats = this.options.formats.join(',');
    }
    if (typeof this.options.torch === 'boolean') {
      producerOptions.torch = String(this.options.torch);
    }
    if (typeof this.options.zoom === 'number') {
      producerOptions.zoom = String(this.options.zoom);
    }
    if (typeof this.options.scanIntervalMs === 'number') {
      producerOptions.scanIntervalMs = String(this.options.scanIntervalMs);
    }
    if (typeof this.options.paused === 'boolean') {
      producerOptions.paused = String(this.options.paused);
    }

    try {
      if (this.options.onBarcodeScanned) {
        const callback = this.options.onBarcodeScanned;
        this.listenerHandle = await BarcodeScanner.addListener('barcodeScanned', (event) => {
          if (event.surfaceId === this.surfaceId) {
            callback(event);
          }
        });
      }

      this.client = new NativeSurfaceClient(this.canvas, {
        surfaceId: this.surfaceId,
        producer: 'barcode-scanner',
        width: this.options.width,
        height: this.options.height,
        fps: this.options.fps ?? 30,
        bitrate: this.options.bitrate ?? 8_000_000,
        useWorker: this.options.useWorker ?? false,
        forwardInput: this.options.forwardInput,
        autoResize: this.options.autoResize,
        options: producerOptions,
        onTelemetry: this.options.onTelemetry,
        onError: this.options.onError,
      });

      await this.client.start();
      this.workerUsed = this.options.useWorker === true;
    } catch (error) {
      await this.cleanupListener();
      if (this.client) {
        await this.client.stop().catch(() => undefined);
        this.client = null;
      }
      throw error;
    }
  }

  /**
   * Stop the live camera stream, release native resources, and remove the internal scan listener.
   */
  public stop(): Promise<void> {
    this.startPromise = undefined;
    const stop = this.transition.then(async () => {
      const client = this.client;
      await this.cleanupListener();
      if (client) {
        await client.stop();
        if (this.client === client) this.client = null;
      }
    });
    this.transition = stop.catch(() => undefined);
    return stop;
  }

  /**
   * Enable or disable the camera torch on the active scanner surface.
   */
  public async setTorch(enabled: boolean): Promise<void> {
    await this.sendCommand('setTorch', { enabled: String(enabled) });
  }

  /**
   * Switch between front and back cameras, or select a specific `lensFacing`.
   */
  public async flip(lensFacing?: LensFacing): Promise<LensFacing | undefined> {
    const payload = lensFacing ? { lensFacing, position: lensFacing } : undefined;
    const response = await this.sendCommand('flip', payload);
    const nextLens = response.result?.lensFacing ?? response.result?.position;
    return nextLens === 'front' || nextLens === 'back' ? nextLens : lensFacing;
  }

  /**
   * Adjust camera zoom factor on the active scanner surface (`1.0` = no zoom).
   */
  public async setZoom(zoom: number): Promise<void> {
    await this.sendCommand('setZoom', { zoom: String(zoom) });
  }

  /**
   * Pause native barcode detection while keeping the live camera canvas running.
   */
  public async pauseScanning(): Promise<void> {
    await this.sendCommand('pauseScanning');
  }

  /**
   * Resume native barcode detection on the active scanner surface.
   */
  public async resumeScanning(): Promise<void> {
    await this.sendCommand('resumeScanning');
  }

  /**
   * Update the active symbology format filter without restarting the camera stream.
   */
  public async setFormats(formats: BarcodeFormat[]): Promise<void> {
    await this.sendCommand('setFormats', { formats: formats.join(',') });
  }

  /**
   * Send a raw producer command to the underlying `barcode-scanner` native surface.
   */
  public async sendCommand(command: string, payload?: Record<string, string>): Promise<SendSurfaceCommandResult> {
    if (!this.client) {
      return { result: {} };
    }
    return this.client.sendCommand(command, payload);
  }

  private async cleanupListener(): Promise<void> {
    if (this.listenerHandle) {
      await this.listenerHandle.remove().catch(() => undefined);
      this.listenerHandle = null;
    }
  }
}
