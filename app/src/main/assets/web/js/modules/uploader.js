/**
 * File & Folder Upload Handler
 * Supports directory hierarchy traversal, drag-and-drop, and chunked multipart uploads.
 */
import { Api } from '../api.js?v=3';
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';

export async function getFileFromEntry(fileEntry) {
    return new Promise((resolve, reject) => {
        fileEntry.file(resolve, reject);
    });
}

export async function readAllDirectoryEntries(directoryReader) {
    const entries = [];
    let readEntries = await new Promise((resolve, reject) => {
        directoryReader.readEntries(resolve, reject);
    });
    while (readEntries && readEntries.length > 0) {
        entries.push(...readEntries);
        readEntries = await new Promise((resolve, reject) => {
            directoryReader.readEntries(resolve, reject);
        });
    }
    return entries;
}

export async function traverseEntry(entry, path = '') {
    if (entry.isFile) {
        const file = await getFileFromEntry(entry);
        const relPath = path ? `${path}/${file.name}` : file.name;
        Object.defineProperty(file, 'relativePath', { value: relPath, writable: true, configurable: true });
        return { files: [file], emptyDirs: [] };
    } else if (entry.isDirectory) {
        const dirPath = path ? `${path}/${entry.name}` : entry.name;
        const reader = entry.createReader();
        const entries = await readAllDirectoryEntries(reader);
        if (!entries || entries.length === 0) {
            return { files: [], emptyDirs: [dirPath] };
        }
        const files = [];
        const emptyDirs = [];
        for (const child of entries) {
            const res = await traverseEntry(child, dirPath);
            files.push(...res.files);
            emptyDirs.push(...res.emptyDirs);
        }
        return { files, emptyDirs };
    }
    return { files: [], emptyDirs: [] };
}

export async function extractDataTransferItems(dataTransfer) {
    const items = dataTransfer.items;
    if (items && items.length > 0 && typeof items[0].webkitGetAsEntry === 'function') {
        const files = [];
        const emptyDirs = [];
        for (let i = 0; i < items.length; i++) {
            const item = items[i];
            const entry = (typeof item.webkitGetAsEntry === 'function') ? item.webkitGetAsEntry() : null;
            if (entry) {
                const res = await traverseEntry(entry);
                files.push(...res.files);
                emptyDirs.push(...res.emptyDirs);
            }
        }
        if (files.length > 0 || emptyDirs.length > 0) {
            return { files, emptyDirs };
        }
    }
    const rawFiles = Array.from(dataTransfer.files || []);
    return { files: rawFiles, emptyDirs: [] };
}

export async function uploadRecursivePayload(targetPath, files, emptyDirs = [], onProgress) {
    for (const emptyDir of emptyDirs) {
        const fullDir = targetPath ? `${targetPath}/${emptyDir}` : emptyDir;
        const lastSlash = fullDir.lastIndexOf('/');
        const parent = lastSlash >= 0 ? fullDir.substring(0, lastSlash) : '';
        const name = lastSlash >= 0 ? fullDir.substring(lastSlash + 1) : fullDir;
        try {
            await Api.createFolder(parent, name);
        } catch (e) {
            console.warn('Could not pre-create directory:', fullDir, e);
        }
    }
    if (files.length > 0) {
        return await Api.uploadFiles(targetPath, files, onProgress);
    }
    return { success: true, uploaded: 0 };
}

export function setupWorkspaceDrop(navigateTo) {
    const ws = document.getElementById('workspaceView');
    const overlay = document.getElementById('workspaceDropOverlay');
    const label = document.getElementById('workspaceDropLabel');
    const progWrap = document.getElementById('workspaceDropProgressWrap');
    const progBar = document.getElementById('workspaceDropProgress');
    if (!ws || !overlay) return;
    let dragDepth = 0;
    const showOverlay = () => {
        overlay.classList.remove('d-none');
        overlay.classList.add('d-flex');
        if (label) label.textContent = `to ${State.currentPath || 'root'}`;
    };
    const hideOverlay = () => {
        overlay.classList.add('d-none');
        overlay.classList.remove('d-flex');
        dragDepth = 0;
        if (progWrap) progWrap.classList.add('d-none');
        if (progBar) progBar.style.width = '0%';
    };

    ws.addEventListener('dragenter', (e) => { e.preventDefault(); dragDepth++; showOverlay(); });
    ws.addEventListener('dragover', (e) => { e.preventDefault(); e.dataTransfer.dropEffect = 'copy'; });
    ws.addEventListener('dragleave', (e) => { e.preventDefault(); dragDepth--; if (dragDepth <= 0) hideOverlay(); });
    overlay.addEventListener('dragover', (e) => { e.preventDefault(); });

    const handleDrop = async (e) => {
        e.preventDefault();
        const dt = e.dataTransfer;
        if (!dt) { hideOverlay(); return; }
        showOverlay();
        if (progWrap) progWrap.classList.remove('d-none');
        if (label) label.textContent = 'Scanning dropped items...';
        try {
            const { files, emptyDirs } = await extractDataTransferItems(dt);
            if (files.length === 0 && emptyDirs.length === 0) {
                hideOverlay();
                return;
            }
            if (label) label.textContent = `Uploading ${files.length} file(s)...`;
            await uploadRecursivePayload(State.currentPath, files, emptyDirs, (pct) => {
                if (progBar) progBar.style.width = `${pct}%`;
            });
            UI.showToast('Upload Complete', `Uploaded ${files.length} file(s)${emptyDirs.length ? ` and created ${emptyDirs.length} folder(s)` : ''}`, 'success');
            navigateTo(State.currentPath, true);
        } catch (err) {
            UI.showToast('Upload Failed', err.message, 'danger');
        } finally {
            hideOverlay();
        }
    };

    overlay.addEventListener('drop', handleDrop);
    ws.addEventListener('drop', handleDrop);
}

