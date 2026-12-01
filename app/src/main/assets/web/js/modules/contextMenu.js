/**
 * Context Menu Orchestrator
 * Manages right-click context menus for table rows and empty workspace areas.
 */
import { Api } from '../api.js?v=3';
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';
import { ImageViewer } from '../imageViewer.js?v=3';
import { PdfViewer } from '../pdfViewer.js?v=3';
import { AudioPlayer } from '../audioPlayer.js?v=3';
import { Player } from '../player.js?v=3';
import { Editor } from '../editor.js?v=3';

let contextMenuItem = null;

function closeRowActionsSheet() {
    const sheet = document.getElementById('rowActionsSheet');
    if (!sheet) return;
    const menu = sheet.querySelector('#rowContextMenu');
    if (!menu) return;

    if (sheet.open) sheet.close();
    menu.classList.add('d-none');
    sheet.before(menu);
}

export function getContextMenuItem() {
    return contextMenuItem;
}

export function setContextMenuItem(item) {
    contextMenuItem = item;
}

export function showRowContextMenu(e, item) {
    contextMenuItem = item;
    hideAllContextMenus(true);

    const menu = document.getElementById('rowContextMenu');
    if (!menu) return;

    const isVideo = UI.isVideo(item);
    const isAudio = UI.isAudio(item);
    const isPdf = UI.isPdf(item);
    const isImage = UI.isImage(item);
    const isEditable = UI.isEditable(item);

    const btnOpen = menu.querySelector('[data-action="open"]');
    const btnPreviewImage = menu.querySelector('[data-action="preview-image"]');
    const btnPreviewPdf = menu.querySelector('[data-action="preview-pdf"]');
    const btnPlayAudio = menu.querySelector('[data-action="play-audio"]');
    const btnStream = menu.querySelector('[data-action="stream"]');
    const btnEdit = menu.querySelector('[data-action="edit"]');
    const btnDownload = menu.querySelector('[data-action="download"]');
    const btnDownloadZip = menu.querySelector('[data-action="download-zip"]');

    if (btnOpen) btnOpen.classList.toggle('d-none', !item.isDirectory);
    if (btnPreviewImage) btnPreviewImage.classList.toggle('d-none', !isImage);
    if (btnPreviewPdf) btnPreviewPdf.classList.toggle('d-none', !isPdf);
    if (btnPlayAudio) btnPlayAudio.classList.toggle('d-none', !isAudio);
    if (btnStream) btnStream.classList.toggle('d-none', !isVideo);
    if (btnEdit) btnEdit.classList.toggle('d-none', !isEditable);
    if (btnDownload) {
        btnDownload.classList.toggle('d-none', item.isDirectory);
        if (!item.isDirectory) {
            btnDownload.href = `/api/stream?path=${encodeURIComponent(item.path)}&download=true`;
        }
    }
    if (btnDownloadZip) {
        const isMultiSelect = State.selectedPaths.size > 1 && State.selectedPaths.has(item.path);
        btnDownloadZip.classList.remove('d-none');
        if (isMultiSelect) {
            btnDownloadZip.innerHTML = '<ion-icon name="archive"></ion-icon> Download Selected as ZIP';
        } else if (item.isDirectory) {
            btnDownloadZip.innerHTML = '<ion-icon name="archive"></ion-icon> Download Folder as ZIP';
        } else {
            btnDownloadZip.innerHTML = '<ion-icon name="archive"></ion-icon> Download as ZIP';
        }
    }

    menu.classList.remove('d-none', 'closing');

    const sheet = document.getElementById('rowActionsSheet');
    if (e.anchor && window.innerWidth < 768 && typeof sheet.showModal === 'function') {
        document.getElementById('rowActionsTitle').textContent = item.name;
        sheet.append(menu);
        sheet.showModal();
        return;
    }

    // Position menu and ensure it doesn't overflow viewport
    menu.style.left = `${Math.max(8, Math.min(e.clientX, window.innerWidth - menu.offsetWidth - 8))}px`;
    menu.style.top = `${Math.max(8, Math.min(e.clientY, window.innerHeight - menu.offsetHeight - 8))}px`;
}

export function showEmptyAreaContextMenu(e) {
    contextMenuItem = null;
    hideAllContextMenus(true);

    const menu = document.getElementById('emptyAreaContextMenu');
    if (!menu) return;

    menu.classList.remove('d-none', 'closing');

    const menuWidth = 180;
    const menuHeight = 200;
    let x = e.clientX;
    let y = e.clientY;

    if (x + menuWidth > window.innerWidth) {
        x = window.innerWidth - menuWidth - 8;
    }
    if (y + menuHeight > window.innerHeight) {
        y = window.innerHeight - menuHeight - 8;
    }

    menu.style.left = `${Math.max(8, x)}px`;
    menu.style.top = `${Math.max(8, y)}px`;
}

export function hideAllContextMenus(immediate = false) {
    closeRowActionsSheet();
    const menus = [
        document.getElementById('rowContextMenu'),
        document.getElementById('emptyAreaContextMenu')
    ];

    menus.forEach(menu => {
        if (!menu || menu.classList.contains('d-none')) return;
        if (immediate) {
            menu.classList.add('d-none');
            menu.classList.remove('closing');
        } else {
            menu.classList.add('closing');
            setTimeout(() => {
                if (!menu.classList.contains('closing')) return;
                menu.classList.add('d-none');
                menu.classList.remove('closing');
            }, 100);
        }
    });
}

export function setupContextMenu({ navigateTo, promptRename, promptDelete, toggleCurtain, uploadModalInstance }) {
    const rowMenu = document.getElementById('rowContextMenu');
    const emptyMenu = document.getElementById('emptyAreaContextMenu');
    const workspace = document.getElementById('workspaceView');
    const sheet = document.getElementById('rowActionsSheet');
    document.getElementById('btnCloseRowActions').addEventListener('click', closeRowActionsSheet);
    sheet.addEventListener('click', (event) => {
        if (event.target === sheet) closeRowActionsSheet();
    });
    sheet.addEventListener('keydown', (event) => event.stopPropagation());
    sheet.addEventListener('close', () => {
        if (!sheet.open) closeRowActionsSheet();
    });

    // Dismiss context menus on outside click with 100ms linear fade out
    document.addEventListener('click', (e) => {
        if (!sheet.contains(e.target) && (!rowMenu || !rowMenu.contains(e.target)) && (!emptyMenu || !emptyMenu.contains(e.target))) {
            hideAllContextMenus(false);
        }
    });

    // Right-click on empty area in file browser / workspace
    if (workspace) {
        workspace.addEventListener('contextmenu', (e) => {
            if (e.target.closest('.file-empty-state')) {
                e.preventDefault();
                return;
            }
            // Check if right click landed on a table row or action button
            if (e.target.closest('#fileTableBody tr')) {
                return; // Handled by row listener
            }
            e.preventDefault();
            showEmptyAreaContextMenu(e);
        });
    }

    // Dismiss if right-clicking outside table rows and workspace
    document.addEventListener('contextmenu', (e) => {
        if (!e.target.closest('#fileTableBody tr') && !e.target.closest('#workspaceView')) {
            hideAllContextMenus();
        }
    });

    // Row Menu Actions
    if (rowMenu) {
        rowMenu.querySelectorAll('[data-action]').forEach(btn => {
            btn.addEventListener('click', () => {
                const action = btn.getAttribute('data-action');
                if (!contextMenuItem) return;

                const item = contextMenuItem;
                hideAllContextMenus();

                if (action === 'open') {
                    if (item.isDirectory) navigateTo(item.path);
                } else if (action === 'preview-image') {
                    ImageViewer.open(item.path, item.name);
                } else if (action === 'preview-pdf') {
                    PdfViewer.open(item.path, item.name);
                } else if (action === 'play-audio') {
                    AudioPlayer.play(item.path, item.name);
                } else if (action === 'stream') {
                    Player.play(item.path, item.name);
                } else if (action === 'edit') {
                    Editor.open(item.path, item.name);
                } else if (action === 'download-zip') {
                    if (State.selectedPaths.size > 1 && State.selectedPaths.has(item.path)) {
                        const sel = [...State.selectedPaths];
                        const pathsParam = sel.join(',');
                        const a = document.createElement('a');
                        a.href = `/api/zip?paths=${encodeURIComponent(pathsParam)}`;
                        a.download = 'selected_files.zip';
                        document.body.appendChild(a);
                        a.click();
                        a.remove();
                        UI.showToast('Download ZIP', `Downloading ${sel.length} selected files as ZIP archive...`, 'success');
                    } else {
                        const a = document.createElement('a');
                        a.href = `/api/zip?path=${encodeURIComponent(item.path)}`;
                        a.download = `${item.name || 'archive'}.zip`;
                        document.body.appendChild(a);
                        a.click();
                        a.remove();
                        UI.showToast('Download ZIP', `Started ZIP download of "${item.name}"`, 'success');
                    }
                } else if (action === 'rename') {
                    promptRename(item.path, item.name);
                } else if (action === 'delete') {
                    promptDelete(item.path, item.name);
                } else if (action === 'properties') {
                    UI.showPropertiesModal(item);
                }
            });
        });
    }

    // Empty Area Menu Actions
    if (emptyMenu) {
        emptyMenu.querySelectorAll('[data-action]').forEach(btn => {
            btn.addEventListener('click', () => {
                const action = btn.getAttribute('data-action');
                hideAllContextMenus();

                if (action === 'new-folder') {
                    const curtainFolder = document.getElementById('curtainNewFolder');
                    const curtainFile = document.getElementById('curtainNewFile');
                    if (curtainFile) toggleCurtain(curtainFile, false);
                    if (curtainFolder) toggleCurtain(curtainFolder, true);
                } else if (action === 'new-file') {
                    const curtainFolder = document.getElementById('curtainNewFolder');
                    const curtainFile = document.getElementById('curtainNewFile');
                    if (curtainFolder) toggleCurtain(curtainFolder, false);
                    if (curtainFile) toggleCurtain(curtainFile, true);
                } else if (action === 'upload') {
                    if (uploadModalInstance) uploadModalInstance.show();
                } else if (action === 'download-current-zip') {
                    const folderName = State.meta?.currentName || 'folder';
                    const a = document.createElement('a');
                    a.href = `/api/zip?path=${encodeURIComponent(State.currentPath || '')}`;
                    a.download = `${folderName}.zip`;
                    document.body.appendChild(a);
                    a.click();
                    a.remove();
                    UI.showToast('Download ZIP', `Started ZIP download of folder "${folderName}"`, 'success');
                } else if (action === 'refresh') {
                    navigateTo(State.currentPath);
                } else if (action === 'properties') {
                    UI.showPropertiesModal(null);
                }
            });
        });
    }
}

/**
 * Vertical drag-to-select with full-width selection marquee
 */
