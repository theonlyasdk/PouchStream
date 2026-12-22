/**
 * Media Metadata Extractor Module
 * Extracts embedded track & video titles from ID3, MP4, and MKV binaries.
 */
export const Metadata = {
    sanitizeTitle(raw) {
        if (typeof raw !== 'string') return null;
        const cleaned = raw.replace(/\0/g, '').replace(/[\x00-\x1F\x7F-\x9F]/g, '').trim();
        if (!cleaned || cleaned.includes('\uFFFD')) return null;
        if (!/[\p{L}\p{N}]/u.test(cleaned)) return null;
        return cleaned;
    },

    decodeUtf8Strict(bytes) {
        try {
            return new TextDecoder('utf-8', { fatal: true }).decode(bytes);
        } catch (_) {
            return null;
        }
    },

    parseId3Title(bytes) {
        try {
            if (bytes.length < 10 || bytes[0] !== 0x49 || bytes[1] !== 0x44 || bytes[2] !== 0x33) return null;
            const tagSize = ((bytes[6] & 0x7F) << 21) | ((bytes[7] & 0x7F) << 14) | ((bytes[8] & 0x7F) << 7) | (bytes[9] & 0x7F);
            const maxLen = Math.min(bytes.length, tagSize + 10);
            let offset = 10;
            while (offset + 10 < maxLen) {
                const frameId = String.fromCharCode(bytes[offset], bytes[offset + 1], bytes[offset + 2], bytes[offset + 3]);
                if (frameId === '\x00\x00\x00\x00' || !/^[A-Z0-9]{4}$/.test(frameId)) break;
                let frameSize = (bytes[offset + 4] << 24) | (bytes[offset + 5] << 16) | (bytes[offset + 6] << 8) | bytes[offset + 7];
                if (frameSize <= 0 || offset + 10 + frameSize > maxLen) {
                    frameSize = ((bytes[offset + 4] & 0x7F) << 21) | ((bytes[offset + 5] & 0x7F) << 14) | ((bytes[offset + 6] & 0x7F) << 7) | (bytes[offset + 7] & 0x7F);
                }
                if (frameSize <= 0 || offset + 10 + frameSize > maxLen) break;

                if (frameId === 'TIT2') {
                    const encoding = bytes[offset + 10];
                    const dataBytes = bytes.subarray(offset + 11, offset + 10 + frameSize);
                    let title = '';
                    if (encoding === 0) {
                        title = new TextDecoder('iso-8859-1').decode(dataBytes);
                    } else if (encoding === 1 || encoding === 2) {
                        title = new TextDecoder('utf-16').decode(dataBytes);
                    } else {
                        title = this.decodeUtf8Strict(dataBytes);
                    }
                    const sanitized = this.sanitizeTitle(title);
                    if (sanitized) return sanitized;
                }
                offset += 10 + frameSize;
            }
        } catch (_) {}
        return null;
    },

    isMp4Container(bytes) {
        if (bytes.length < 12) return false;
        const type = String.fromCharCode(bytes[4], bytes[5], bytes[6], bytes[7]);
        return type === 'ftyp' || type === 'moov' || type === 'mdat' || type === 'free' || type === 'wide';
    },

    parseMp4Title(bytes) {
        try {
            if (!this.isMp4Container(bytes)) return null;
            for (let i = 0; i < bytes.length - 16; i++) {
                const isNam = bytes[i] === 0xA9 && bytes[i + 1] === 0x6E && bytes[i + 2] === 0x61 && bytes[i + 3] === 0x6D;
                const isTitl = bytes[i] === 0x74 && bytes[i + 1] === 0x69 && bytes[i + 2] === 0x74 && bytes[i + 3] === 0x6C;
                if (isNam || isTitl) {
                    for (let j = i + 4; j < Math.min(bytes.length - 8, i + 32); j++) {
                        if (bytes[j] === 0x64 && bytes[j + 1] === 0x61 && bytes[j + 2] === 0x74 && bytes[j + 3] === 0x61) {
                            const dataSize = (bytes[j - 4] << 24) | (bytes[j - 3] << 16) | (bytes[j - 2] << 8) | bytes[j - 1];
                            const dataType = (bytes[j + 4] << 24) | (bytes[j + 5] << 16) | (bytes[j + 6] << 8) | bytes[j + 7];
                            if (dataType !== 1 && dataType !== 2) continue;
                            const textStart = j + 12;
                            const textLen = dataSize >= 16 ? Math.min(dataSize - 16, bytes.length - textStart) : 0;
                            if (textLen > 0 && textLen < 500) {
                                const textBytes = bytes.subarray(textStart, textStart + textLen);
                                const decoded = dataType === 2
                                    ? new TextDecoder('utf-16be').decode(textBytes)
                                    : this.decodeUtf8Strict(textBytes);
                                const title = this.sanitizeTitle(decoded);
                                if (title) return title;
                            }
                        }
                    }
                }
            }
        } catch (_) {}
        return null;
    },

    isMkvContainer(bytes) {
        return bytes.length >= 4 && bytes[0] === 0x1A && bytes[1] === 0x45 && bytes[2] === 0xDF && bytes[3] === 0xA3;
    },

    parseMkvTitle(bytes) {
        try {
            if (!this.isMkvContainer(bytes)) return null;
            for (let i = 4; i < bytes.length - 6; i++) {
                // Stop scanning once media Cluster (0x1F43B675) begins
                if (bytes[i] === 0x1F && bytes[i + 1] === 0x43 && bytes[i + 2] === 0xB6 && bytes[i + 3] === 0x75) {
                    break;
                }
                if (bytes[i] === 0x7B && bytes[i + 1] === 0xA9) {
                    let len = 0;
                    const lenByte = bytes[i + 2];
                    let numBytes = 0;
                    let mask = 0x80;
                    for (let b = 0; b < 8; b++) {
                        if ((lenByte & mask) !== 0) {
                            numBytes = b + 1;
                            len = lenByte & ~mask;
                            break;
                        }
                        mask >>= 1;
                    }
                    if (numBytes > 0 && numBytes <= 4) {
                        for (let b = 1; b < numBytes; b++) {
                            len = (len << 8) | bytes[i + 2 + b];
                        }
                        const textStart = i + 2 + numBytes;
                        if (len > 0 && len < 500 && textStart + len <= bytes.length) {
                            const textBytes = bytes.subarray(textStart, textStart + len);
                            const title = this.sanitizeTitle(this.decodeUtf8Strict(textBytes));
                            if (title) return title;
                        }
                    }
                }
            }
        } catch (_) {}
        return null;
    },

    async extractVideoMetadataTitle(path, fallbackName) {
        if (!path) return fallbackName;
        try {
            const streamUrl = `/api/stream?path=${encodeURIComponent(path)}`;
            const resp = await fetch(streamUrl, {
                headers: { 'Range': 'bytes=0-131071' }
            });
            if (resp.ok || resp.status === 206) {
                const buffer = await resp.arrayBuffer();
                const bytes = new Uint8Array(buffer);

                const id3Title = this.parseId3Title(bytes);
                if (id3Title) return id3Title;

                const mkvTitle = this.parseMkvTitle(bytes);
                if (mkvTitle) return mkvTitle;

                const mp4Title = this.parseMp4Title(bytes);
                if (mp4Title) return mp4Title;
            }
        } catch (err) {
            console.warn('Could not extract video metadata title:', err);
        }
        return fallbackName;
    }
};
