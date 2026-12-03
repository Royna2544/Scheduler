// The worker, WebAssembly and language models are served alongside the page.
export async function createLocalWorker(onProgress = () => {}) {
  const vendor = new URL('../vendor/', import.meta.url);
  const { default: Tesseract } = await import(new URL('tesseract.esm.min.js', vendor).href);
  return Tesseract.createWorker(['kor', 'eng'], Tesseract.OEM.LSTM_ONLY, {
    workerPath: new URL('worker.min.js', vendor).href,
    workerBlobURL: false,
    corePath: vendor.href,
    langPath: vendor.href,
    logger: onProgress,
  });
}
