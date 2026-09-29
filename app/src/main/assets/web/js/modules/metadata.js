/**
 * Media Metadata Extractor Module
 * Extracts embedded track & video titles from ID3, MP4, and MKV binaries.
 */
export const Metadata = {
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
                        title = new TextDecoder('utf-8').decode(dataBytes);
                    }
                    title = title.replace(/\0/g, '').replace(/[\x00-\x1F\x7F-\x9F]/g, '').trim();
                    if (title) return title;
                }
                offset += 10 + frameSize;
            }
        } catch (_) {}
        return null;
    },

    parseMp4Title(bytes) {
        try {
            for (let i = 0; i < bytes.length - 16; i++) {
                const isNam = bytes[i] === 0xA9 && bytes[i + 1] === 0x6E && bytes[i + 2] === 0x61 && bytes[i + 3] === 0x6D;
                const isTitl = bytes[i] === 0x74 && bytes[i + 1] === 0x69 && bytes[i + 2] === 0x74 && bytes[i + 3] === 0x6C;
                if (isNam || isTitl) {
                    for (let j = i + 4; j < Math.min(bytes.length - 8, i + 32); j++) {
                        if (bytes[j] === 0x64 && bytes[j + 1] === 0x61 && bytes[j + 2] === 0x74 && bytes[j + 3] === 0x61) {
                            const dataSize = (bytes[j - 4] << 24) | (bytes[j - 3] << 16) | (bytes[j - 2] << 8) | bytes[j - 1];
                            const textStart = j + 12;
                            const textLen = Math.min(dataSize > 16 ? dataSize - 16 : 256, bytes.length - textStart);
                            if (textLen > 0 && textLen < 500) {
                                const textBytes = bytes.subarray(textStart, textStart + textLen);
                                const title = new TextDecoder('utf-8').decode(textBytes).replace(/[\x00-\x1F\x7F-\x9F]/g, '').trim();
                                if (title.length > 0) return title;
                            }
                        }
                    }
                }
            }
        } catch (_) {}
        return null;
    },

    parseMkvTitle(bytes) {
        try {
            for (let i = 0; i < bytes.length - 6; i++) {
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
                            const title = new TextDecoder('utf-8').decode(textBytes).replace(/[\x00-\x1F\x7F-\x9F]/g, '').trim();
                            if (title.length > 0) return title;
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
