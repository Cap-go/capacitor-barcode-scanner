import './style.css';

import { BarcodeFormat, BarcodeScanner } from '@capgo/capacitor-barcode-scanner';
import { Capacitor } from '@capacitor/core';

// @capgo/capacitor-updater has no Capacitor 9 release yet. No-op stand-in for the example app until it does.
const CapacitorUpdater = {
  notifyAppReady: async () => undefined,
};

const output = document.getElementById('plugin-output');
const imageInput = document.getElementById('image-file');

const setOutput = (value) => {
  output.textContent = typeof value === 'string' ? value : JSON.stringify(value, null, 2);
};

const runAction = async (fn) => {
  try {
    const result = await fn();
    setOutput(result === undefined ? 'OK' : result);
  } catch (error) {
    setOutput(`Error: ${error?.message ?? error}`);
  }
};

if (Capacitor.isNativePlatform()) {
  void CapacitorUpdater.notifyAppReady().catch((error) => {
    console.error('CapacitorUpdater.notifyAppReady failed', error);
  });
}

document.getElementById('btn-scan').addEventListener('click', () => {
  void runAction(() => BarcodeScanner.scan());
});

document.getElementById('btn-scan-qr').addEventListener('click', () => {
  void runAction(() => BarcodeScanner.scan({ formats: [BarcodeFormat.QR_CODE] }));
});

document.getElementById('btn-toggle-torch').addEventListener('click', () => {
  void runAction(() => BarcodeScanner.toggleTorch());
});

document.getElementById('btn-is-supported').addEventListener('click', () => {
  void runAction(() => BarcodeScanner.isSupported());
});

document.getElementById('btn-torch-available').addEventListener('click', () => {
  void runAction(() => BarcodeScanner.isTorchAvailable());
});

document.getElementById('btn-check-perms').addEventListener('click', () => {
  void runAction(() => BarcodeScanner.checkPermissions());
});

document.getElementById('btn-request-perms').addEventListener('click', () => {
  void runAction(() => BarcodeScanner.requestPermissions());
});

document.getElementById('btn-open-settings').addEventListener('click', () => {
  void runAction(() => BarcodeScanner.openSettings());
});

document.getElementById('btn-get-version').addEventListener('click', () => {
  void runAction(() => BarcodeScanner.getPluginVersion());
});

imageInput.addEventListener('change', () => {
  const file = imageInput.files?.[0];
  if (!file) return;
  const reader = new FileReader();
  reader.onload = () => {
    if (typeof reader.result === 'string') {
      void runAction(() => BarcodeScanner.readBarcodesFromImage({ base64: reader.result }));
    }
  };
  reader.readAsDataURL(file);
});
