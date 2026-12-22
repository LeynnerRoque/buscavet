/**
 * Compresses/resizes avatar images (up to 10 MB input) in-browser to a sharp
 * 512px WebP/JPEG thumbnail (~25-70 KB) so uploads, DB reads, and chat/card renders stay instant.
 */
export function compressAvatarFile(file, { maxDimension = 512, quality = 0.84 } = {}) {
    return new Promise((resolve, reject) => {
        const reader = new FileReader();
        reader.onerror = () => reject(new Error("Falha ao ler o arquivo de imagem."));
        reader.onload = () => {
            const rawDataUrl = typeof reader.result === "string" ? reader.result : null;
            if (!rawDataUrl) {
                reject(new Error("Arquivo de imagem inválido."));
                return;
            }
            // Keep already-small images (< 120 KB) without re-encoding
            if (file.size <= 120 * 1024) {
                resolve(rawDataUrl);
                return;
            }
            const img = new Image();
            img.onload = () => {
                try {
                    const ratio = Math.min(1, maxDimension / Math.max(img.naturalWidth || 1, img.naturalHeight || 1));
                    const targetW = Math.max(1, Math.round((img.naturalWidth || maxDimension) * ratio));
                    const targetH = Math.max(1, Math.round((img.naturalHeight || maxDimension) * ratio));
                    const canvas = document.createElement("canvas");
                    canvas.width = targetW;
                    canvas.height = targetH;
                    const ctx = canvas.getContext("2d");
                    if (!ctx) {
                        resolve(rawDataUrl);
                        return;
                    }
                    ctx.drawImage(img, 0, 0, targetW, targetH);
                    const preferredMime = file.type === "image/png" ? "image/webp" : "image/jpeg";
                    const compressed = canvas.toDataURL(preferredMime, quality);
                    resolve(compressed.length < rawDataUrl.length ? compressed : rawDataUrl);
                } catch {
                    resolve(rawDataUrl);
                }
            };
            img.onerror = () => resolve(rawDataUrl);
            img.src = rawDataUrl;
        };
        reader.readAsDataURL(file);
    });
}
