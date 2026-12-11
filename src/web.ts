import { WebPlugin } from '@capacitor/core';

import { BarcodeFormat } from './definitions';
import type {
  Barcode,
  BarcodeScannerPlugin,
  CornerPoint,
  IsSupportedResult,
  IsTorchAvailableResult,
  PermissionStatus,
  PluginVersionResult,
  ReadBarcodesFromImageOptions,
  ReadBarcodesFromImageResult,
  ScanResult,
} from './definitions';

interface DetectedBarcodeLike {
  rawValue: string;
  format: string;
  cornerPoints?: { x: number; y: number }[];
}

interface BarcodeDetectorLike {
  detect(image: ImageBitmapSource): Promise<DetectedBarcodeLike[]>;
}

interface BarcodeDetectorConstructorLike {
  new (options?: { formats?: string[] }): BarcodeDetectorLike;
  getSupportedFormats?: () => Promise<string[]>;
}

const TO_WEB_FORMAT: Record<BarcodeFormat, string> = {
  [BarcodeFormat.AZTEC]: 'aztec',
  [BarcodeFormat.CODABAR]: 'codabar',
  [BarcodeFormat.CODE_39]: 'code_39',
  [BarcodeFormat.CODE_93]: 'code_93',
  [BarcodeFormat.CODE_128]: 'code_128',
  [BarcodeFormat.DATA_MATRIX]: 'data_matrix',
  [BarcodeFormat.EAN_8]: 'ean_8',
  [BarcodeFormat.EAN_13]: 'ean_13',
  [BarcodeFormat.ITF]: 'itf',
  [BarcodeFormat.PDF_417]: 'pdf417',
  [BarcodeFormat.QR_CODE]: 'qr_code',
  [BarcodeFormat.UPC_A]: 'upc_a',
  [BarcodeFormat.UPC_E]: 'upc_e',
};

const FROM_WEB_FORMAT: Record<string, BarcodeFormat> = {
  aztec: BarcodeFormat.AZTEC,
  codabar: BarcodeFormat.CODABAR,
  code_39: BarcodeFormat.CODE_39,
  code_93: BarcodeFormat.CODE_93,
  code_128: BarcodeFormat.CODE_128,
  data_matrix: BarcodeFormat.DATA_MATRIX,
  ean_8: BarcodeFormat.EAN_8,
  ean_13: BarcodeFormat.EAN_13,
  itf: BarcodeFormat.ITF,
  pdf417: BarcodeFormat.PDF_417,
  qr_code: BarcodeFormat.QR_CODE,
  upc_a: BarcodeFormat.UPC_A,
  upc_e: BarcodeFormat.UPC_E,
};

function getBarcodeDetectorCtor(): BarcodeDetectorConstructorLike | undefined {
  if (typeof window === 'undefined') {
    return undefined;
  }
  const candidate = (window as unknown as { BarcodeDetector?: BarcodeDetectorConstructorLike }).BarcodeDetector;
  return typeof candidate === 'function' ? candidate : undefined;
}

function loadImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.crossOrigin = 'anonymous';
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error('Failed to load image for barcode scanning.'));
    img.src = src;
  });
}

export class BarcodeScannerWeb extends WebPlugin implements BarcodeScannerPlugin {
  async scan(): Promise<ScanResult> {
    throw this.unimplemented(
      'Interactive camera scanning is not available on web. Use readBarcodesFromImage() or run on iOS/Android.',
    );
  }

  async readBarcodesFromImage(options: ReadBarcodesFromImageOptions): Promise<ReadBarcodesFromImageResult> {
    const DetectorCtor = getBarcodeDetectorCtor();
    if (!DetectorCtor) {
      throw this.unavailable('The BarcodeDetector API is not supported in this browser.');
    }

    const src = this.resolveImageSource(options);
    const image = await loadImage(src);

    let formats: string[] | undefined;
    if (options.formats && options.formats.length > 0) {
      const requested = options.formats
        .map((format) => TO_WEB_FORMAT[format])
        .filter((value): value is string => Boolean(value));
      if (typeof DetectorCtor.getSupportedFormats === 'function') {
        const supported = await DetectorCtor.getSupportedFormats();
        formats = requested.filter((format) => supported.includes(format));
        if (formats.length === 0) {
          return { barcodes: [] };
        }
      } else {
        formats = requested;
      }
    }

    const detector = formats ? new DetectorCtor({ formats }) : new DetectorCtor();
    const detected = await detector.detect(image);

    const barcodes: Barcode[] = detected.map((item) => {
      const mappedFormat = FROM_WEB_FORMAT[item.format] ?? BarcodeFormat.QR_CODE;
      const cornerPoints: CornerPoint[] | undefined = item.cornerPoints?.map((point) => [point.x, point.y]);
      const barcode: Barcode = {
        rawValue: item.rawValue,
        displayValue: item.rawValue,
        format: mappedFormat,
      };
      if (cornerPoints && cornerPoints.length > 0) {
        barcode.cornerPoints = cornerPoints;
      }
      return barcode;
    });

    return { barcodes };
  }

  async isSupported(): Promise<IsSupportedResult> {
    return { supported: Boolean(getBarcodeDetectorCtor()) };
  }

  async isTorchAvailable(): Promise<IsTorchAvailableResult> {
    return { available: false };
  }

  async enableTorch(): Promise<void> {
    throw this.unimplemented('Torch control is not available on web.');
  }

  async disableTorch(): Promise<void> {
    throw this.unimplemented('Torch control is not available on web.');
  }

  async toggleTorch(): Promise<void> {
    throw this.unimplemented('Torch control is not available on web.');
  }

  async checkPermissions(): Promise<PermissionStatus> {
    if (typeof navigator === 'undefined' || !navigator.permissions) {
      return { camera: 'prompt' };
    }
    try {
      const status = await navigator.permissions.query({ name: 'camera' as PermissionName });
      if (status.state === 'granted' || status.state === 'denied' || status.state === 'prompt') {
        return { camera: status.state };
      }
      return { camera: 'prompt' };
    } catch {
      return { camera: 'prompt' };
    }
  }

  async requestPermissions(): Promise<PermissionStatus> {
    if (typeof navigator === 'undefined' || !navigator.mediaDevices?.getUserMedia) {
      throw this.unavailable('Camera permissions API is not available in this browser.');
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: true });
      for (const track of stream.getTracks()) {
        track.stop();
      }
      return { camera: 'granted' };
    } catch {
      return { camera: 'denied' };
    }
  }

  async openSettings(): Promise<void> {
    throw this.unimplemented('Opening system settings is not supported on web.');
  }

  async getPluginVersion(): Promise<PluginVersionResult> {
    return {
      version: 'web',
    };
  }

  private resolveImageSource(options: ReadBarcodesFromImageOptions): string {
    if (options.base64) {
      const trimmed = options.base64.trim();
      if (trimmed.startsWith('data:')) {
        return trimmed;
      }
      return `data:image/png;base64,${trimmed}`;
    }
    if (options.path) {
      return options.path;
    }
    throw new Error('Either "path" or "base64" must be provided to readBarcodesFromImage().');
  }
}
