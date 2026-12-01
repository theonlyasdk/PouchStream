import { setupWorkspaceDrop } from './modules/uploader.js?v=3';
import { setupContextMenu, showRowContextMenu } from './modules/contextMenu.js?v=3';
import { setupDragSelection, setupKeyboardNavigation, getActiveRenameDismiss } from './modules/selection.js?v=3';
import { initFileOperations, promptRename, promptDelete } from './modules/fileOperations.js?v=3';
import { setupSettingsPage, openSettingsView, closeSettingsView } from './modules/settings.js?v=3';
import { openMovieModeView, closeMovieModeView, shouldReopenMovieModeAfterPlayer } from './modules/movieMode.js?v=3';
import { setupBulkActions, setupKeyboardHelp } from './modules/bulkActions.js?v=3';
import { setupUploadDialog } from './modules/uploadDialog.js?v=3';
/**
 * PouchStream Main Orchestration Module
 */
import { Api } from './api.js?v=3';
import { State } from './state.js?v=3';
import { UI } from './ui.js?v=3';
import { Editor } from './editor.js?v=3';
import { Player } from './player.js?v=3';
import { ImageViewer } from './imageViewer.js?v=3';
import { AudioPlayer } from './audioPlayer.js?v=3';
import { PdfViewer } from './pdfViewer.js?v=3';

let pollTimer = null;
let uploadModalInstance = null;
let renameModalInstance = null;
let deleteModalInstance = null;

// Global error logging handlers
window.addEventListener('error', (event) => {
    console.error('JavaScript Error:', event.message, 'at', event.filename, ':', event.lineno);
    if (UI && typeof UI.showToast === 'function') {
        UI.showToast('Runtime Notice', 'An unexpected interface error occurred.', 'warning');
    }
});

window.addEventListener('unhandledrejection', (event) => {
    const msg = event.reason ? (event.reason.message || String(event.reason)) : 'Unknown error';
    const lower = msg.toLowerCase();
    // Subtitle probing tries many filename combinations (e.g. movie.srt, movie.en.srt) — 404 / network failures are expected, silence them
    if (msg.includes('AbortError') || msg.includes('interrupted') || msg.includes('user aborted')
        || lower.includes('failed to fetch') || lower.includes('networkerror') || lower.includes('load failed')
        || lower.includes('subtitle') || msg.includes('HTTP 404') || msg.includes('File not found')) {
        console.warn('Silenced unhandled rejection (subtitle/network probe):', msg);
        event.preventDefault();
        return;
    }
    console.error('Unhandled Promise Rejection:', event.reason);
    if (UI && typeof UI.showToast === 'function') {
        UI.showToast('Error', msg, 'danger');
    }
});

document.addEventListener('DOMContentLoaded', () => {
    initApp();
});

async function initApp() {
    initBootstrapModals();
    initFileOperations({
        navigateTo: (p, s) => navigateTo(p, s),
        renameModalInstance,
        deleteModalInstance
    });
    Editor.init(() => navigateTo(State.currentPath, true, false));
    Player.init(() => {
        if (shouldReopenMovieModeAfterPlayer()) openMovieModeView({ preserveState: true });
    });
    ImageViewer.init();
    AudioPlayer.init();
    PdfViewer.init();

    setupTopBar();
    setupSidebar();
    setupToolbar();
    setupTableSorting();
    setupInlinePopovers();
    setupContextMenu({
        navigateTo,
        promptRename,
        promptDelete,
        toggleCurtain,
        uploadModalInstance
    });
    setupDragSelection();
    setupKeyboardNavigation({ promptRename });
    setupUploadDialog({
        navigateTo,
        getUploadModalInstance: () => uploadModalInstance
    });
    setupSettingsPage({
        onPollingRateChange: () => startLivePolling()
    });
    setupBulkActions({
        navigateTo,
        renderActiveTable
    });
    setupWorkspaceDrop(navigateTo);
    setupKeyboardHelp();

    // Listen for browser Back/Forward navigation
    window.addEventListener('popstate', (e) => {
        const targetPath = (e.state && typeof e.state.path === 'string') ? e.state.path : '';
        // Close editor, player, or image/pdf preview if open
        Editor.close();
        Player.stop();
        ImageViewer.close();
        PdfViewer.close();
        closeMovieModeView();
        if (typeof AudioPlayer !== 'undefined' && AudioPlayer.closeVisualizer) AudioPlayer.closeVisualizer();
        navigateTo(targetPath, false, false);
    });

    await loadServerInfo();
    // Replace initial state with root path
    history.replaceState({ path: '' }, '', window.location.pathname);
    await navigateTo('', false, false);

    startLivePolling();

    // Remember last chosen option in sidebar: if settings was not chosen then only resume playing any other media
    let lastSidebarOption = 'all';
    try {
        lastSidebarOption = localStorage.getItem('app.sidebar:active_option') || 'all';
    } catch (_) {}

    if (lastSidebarOption === 'settings') {
        openSettingsView();
    } else if (lastSidebarOption === 'movie-mode') {
        openMovieModeView();
    } else {
        restoreLastOpenedFile();
    }
}

function restoreLastOpenedFile() {
    try {
        const raw = localStorage.getItem('pouchstream:lastOpenedFile');
        if (!raw) return;
        const { path, name, type } = JSON.parse(raw);
        if (!path || !type) return;
        // Defer slightly so initial UI settles; validate by trying to open — if file gone, clear storage
        setTimeout(() => {
            // Don't restore if user already opened something else
            if (Player.currentPath || Editor.activePath || ImageViewer.currentPath || PdfViewer.activePath || (typeof AudioPlayer !== 'undefined' && AudioPlayer.currentPath)) return;
            if (type === 'video') {
                Player.play(path, name || path.split('/').pop());
            } else if (type === 'editor') {
                Editor.open(path, name || path.split('/').pop()).catch(() => {
                    localStorage.removeItem('pouchstream:lastOpenedFile');
                });
            } else if (type === 'image') {
                ImageViewer.open(path, name || path.split('/').pop());
            } else if (type === 'pdf') {
                PdfViewer.open(path, name || path.split('/').pop());
            }
        }, 400);
    } catch {}
}

function initBootstrapModals() {
    if (!window.bootstrap || !window.bootstrap.Modal) return;

    const uploadEl = document.getElementById('uploadModal');
    if (uploadEl) uploadModalInstance = new window.bootstrap.Modal(uploadEl);

    const renameEl = document.getElementById('renameModal');
    if (renameEl) renameModalInstance = new window.bootstrap.Modal(renameEl);

    const deleteEl = document.getElementById('deleteModal');
    if (deleteEl) deleteModalInstance = new window.bootstrap.Modal(deleteEl);

    // Smooth 100ms linear fade out on dismiss for all Bootstrap dropdowns & dropups
    document.addEventListener('hide.bs.dropdown', (e) => {
        const menu = e.target.querySelector('.dropdown-menu');
        if (menu && !menu.dataset.isFadingOut) {
            e.preventDefault();
            menu.dataset.isFadingOut = 'true';
            menu.classList.add('closing');
            setTimeout(() => {
                const toggleBtn = e.target.querySelector('[data-bs-toggle="dropdown"]');
                const dropdownInstance = toggleBtn && window.bootstrap ? window.bootstrap.Dropdown.getInstance(toggleBtn) : null;
                if (dropdownInstance) {
                    dropdownInstance.hide();
                } else {
                    delete menu.dataset.isFadingOut;
                    menu.classList.remove('closing');
                    menu.classList.remove('show');
                }
            }, 100);
        }
    });

    document.addEventListener('show.bs.dropdown', (e) => {
        const menu = e.target.querySelector('.dropdown-menu');
        if (menu) {
            delete menu.dataset.isFadingOut;
            menu.classList.remove('closing');
        }
    });

    document.addEventListener('hidden.bs.dropdown', (e) => {
        const menu = e.target.querySelector('.dropdown-menu');
        if (menu) {
            delete menu.dataset.isFadingOut;
            menu.classList.remove('closing');
        }
    });
}

async function loadServerInfo() {
    try {
        const info = await Api.getInfo();
        if (info.folderName) {
            State.rootFolderName = info.folderName;
        }

        const urlBadge = document.getElementById('topbarServerUrl');
        if (urlBadge) {
            if ('value' in urlBadge) {
                urlBadge.value = `${window.location.origin}`;
            } else {
                urlBadge.textContent = `${window.location.origin}`;
            }
        }

        const portBadge = document.getElementById('settingsServerPort');
        if (portBadge) {
            portBadge.textContent = info.port || window.location.port || '8080';
        }

        const serverVersion = document.getElementById('settingsServerVersion');
        if (serverVersion && info.version) {
            serverVersion.textContent = info.version;
        }

        const hostOs = document.getElementById('settingsHostOs');
        if (hostOs && info.os) {
            hostOs.textContent = info.os;
        }

        const hostDevice = document.getElementById('settingsHostDevice');
        if (hostDevice && info.device) {
            hostDevice.textContent = info.device;
        }

        const serverEngine = document.getElementById('settingsServerEngine');
        if (serverEngine && info.engine) {
            serverEngine.textContent = info.engine;
        }

        const hostArch = document.getElementById('settingsHostArch');
        if (hostArch && info.arch) {
            hostArch.textContent = info.arch;
        }

        const storageCapacity = document.getElementById('settingsStorageCapacity');
        if (storageCapacity && info.storage && info.storage.totalBytes) {
            const freeGb = (info.storage.freeBytes / (1024 * 1024 * 1024)).toFixed(1);
            const totalGb = (info.storage.totalBytes / (1024 * 1024 * 1024)).toFixed(1);
            storageCapacity.textContent = `${freeGb} GB free of ${totalGb} GB`;
        }

        const statusState = document.getElementById('statusServerState');
        if (statusState) {
            statusState.textContent = 'Server Active';
        }
    } catch (e) {
        console.warn('Could not load server metadata:', e);
        const urlBadge = document.getElementById('topbarServerUrl');
        if (urlBadge && 'value' in urlBadge && urlBadge.value === 'Connecting...') {
            urlBadge.value = window.location.origin;
        }
        const statusState = document.getElementById('statusServerState');
        if (statusState) {
            statusState.textContent = 'Connection Issue';
        }
    }
}

async function navigateTo(path, silent = false, pushHistory = true) {
    if (pushHistory && path !== State.currentPath) {
        history.pushState({ path }, '', window.location.pathname);
    }

    const prevPath = State.currentPath;
    State.setPath(path);

    // Drop stale selection when entering a different folder, otherwise the
    // previously selected row keeps the bulk-actions bar open in the new folder.
    if (State.currentPath !== prevPath && State.selectedPaths.size > 0) {
        State.clearSelection();
        window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
    }

    // Make sure in-content editor / video / image / settings / rename are closed when navigating folders manually
    if (!silent) {
        const dismiss = getActiveRenameDismiss();
        if (dismiss) dismiss();
        closeSettingsView();
        const btnSettings = document.getElementById('btnSidebarSettings');
        if (btnSettings && btnSettings.classList.contains('active')) {
            btnSettings.classList.remove('active');
            btnSettings.removeAttribute('aria-current');
            const fallbackCat = State.activeCategory || 'all';
            const catLink = document.querySelector(`.sidebar-link[data-category="${fallbackCat}"]`) || document.querySelector('.sidebar-link[data-category="all"]');
            if (catLink) {
                catLink.classList.add('active');
                catLink.setAttribute('aria-current', 'page');
            }
            try { localStorage.setItem('app.sidebar:active_option', fallbackCat); } catch (_) {}
        }
        Editor.close();
        Player.stop();
        ImageViewer.close();
        PdfViewer.close();
        if (typeof AudioPlayer !== 'undefined' && AudioPlayer.closeVisualizer) AudioPlayer.closeVisualizer();
        setTableLoading(true);
    }

    try {
        const data = await Api.getFiles(State.currentPath);
        State.items = data.items || [];
        State.signature = data.signature;
        State.meta = {
            folderCount: data.folderCount || 0,
            fileCount: data.fileCount || 0,
            totalSize: data.totalSize || 0,
            currentName: data.currentName || State.rootFolderName,
            parentPath: data.parentPath || ''
        };

        if (!State.currentPath && data.currentName) {
            State.rootFolderName = data.currentName;
        }

        UI.renderBreadcrumbs((p) => navigateTo(p));
        UI.renderStatusbar();
        renderActiveTable();
        UI.renderSidebarStats();
    } catch (e) {
        if (!silent) {
            setTableError(e.message);
        }
        UI.showToast('Navigation Error', e.message, 'danger');
    } finally {
        if (!silent) {
            setTableLoading(false);
        }
    }
}

function renderActiveTable() {
    const dismiss = getActiveRenameDismiss();
    if (dismiss) dismiss();
    UI.renderTable(
        (p) => navigateTo(p),
        (p, name) => { State.pushRecent({path:p, name, isDirectory:false}); Player.play(p, name); },
        (p, name) => { State.pushRecent({path:p, name, isDirectory:false}); Editor.open(p, name); },
        (p, name) => { State.pushRecent({path:p, name, isDirectory:false}); ImageViewer.open(p, name); },
        (p, name) => promptDelete(p, name),
        (p, name) => promptRename(p, name),
        (e, item) => showRowContextMenu(e, item),
        (p, name) => { State.pushRecent({path:p, name, isDirectory:false}); AudioPlayer.play(p, name); },
        (p, name) => { State.pushRecent({path:p, name, isDirectory:false}); PdfViewer.open(p, name); }
    );
}

let loadingTimer = null;

function setTableLoading(isLoading) {
    const loader = document.getElementById('tableLoadingIndicator');
    if (!loader) return;

    if (loadingTimer) {
        clearTimeout(loadingTimer);
        loadingTimer = null;
    }

    if (isLoading) {
        loader.classList.remove('d-none');
    } else {
        loader.classList.add('d-none');
    }
}

function setTableError(msg) {
    const tbody = document.getElementById('fileTableBody');
    if (!tbody) return;
    UI.renderFileEmptyState(false);
    tbody.innerHTML = `
        <tr>
            <td colspan="6" class="text-center py-5 text-danger">
                <ion-icon name="warning-outline" style="font-size: 2rem;" class="d-block mx-auto mb-2"></ion-icon>
                <div class="fw-semibold">Error Loading Directory</div>
                <div class="small text-muted mb-3">${UI.escapeHtml(msg)}</div>
                <button type="button" class="btn btn-sm btn-outline-secondary" id="btnRetry">
                    <ion-icon name="refresh-outline" class="me-1"></ion-icon> Retry
                </button>
            </td>
        </tr>
    `;
    const btnRetry = document.getElementById('btnRetry');
    if (btnRetry) btnRetry.addEventListener('click', () => navigateTo(State.currentPath));
}

function setupTopBar() {
    const btnCopyUrl = document.getElementById('btnCopyServerUrl');
    if (btnCopyUrl) {
        btnCopyUrl.addEventListener('click', () => {
            const urlInput = document.getElementById('topbarServerUrl');
            const url = (urlInput && urlInput.value) ? urlInput.value : window.location.origin;
            navigator.clipboard.writeText(url).then(() => {
                const origHtml = btnCopyUrl.innerHTML;
                btnCopyUrl.innerHTML = '<ion-icon name="checkmark-outline" class="text-success"></ion-icon>';
                setTimeout(() => {
                    btnCopyUrl.innerHTML = origHtml;
                }, 1800);
                UI.showToast('Clipboard', 'Server address copied to clipboard', 'success');
            }).catch(() => {
                UI.showToast('Clipboard Error', 'Failed to copy URL', 'danger');
            });
        });
    }

    // Keep the URL block's left border on the same vertical line as the Download ZIP
    // button below it. The toolbar buttons flex, so measure instead of hardcoding.
    const urlWrap = document.querySelector('.topbar-url-flush-container');
    const zipBtn = document.getElementById('btnDownloadFolderZip');
    const syncUrlBlockWidth = () => {
        if (!urlWrap || !zipBtn || !btnCopyUrl) return;
        const width = btnCopyUrl.getBoundingClientRect().left - zipBtn.getBoundingClientRect().left;
        if (width >= 96 && width <= 560) {
            urlWrap.style.width = `${width}px`;
        }
    };
    syncUrlBlockWidth();
    window.addEventListener('resize', syncUrlBlockWidth);
    const settleSync = () => setTimeout(() => requestAnimationFrame(syncUrlBlockWidth), 150);
    if (document.fonts && document.fonts.ready) {
        document.fonts.ready.then(settleSync).catch(() => {});
    }
    if (typeof ResizeObserver !== 'undefined') {
        // Font loading and label changes resize the toolbar buttons after first paint.
        const observer = new ResizeObserver(() => syncUrlBlockWidth());
        observer.observe(zipBtn);
        observer.observe(btnCopyUrl);
        window.__pouchTopbarUrlObserver = observer;
    }
    // Late font/label settling can still change the ZIP button width.
    setTimeout(syncUrlBlockWidth, 400);
    setTimeout(syncUrlBlockWidth, 1200);
}

function setupSidebar() {
    const btnToggle = document.getElementById('btnToggleSidebar');
    const sidebar = document.getElementById('portalSidebar');

    if (btnToggle && sidebar) {
        setupSidebarToggle(btnToggle, sidebar);
    }

    const links = document.querySelectorAll('.sidebar-link[data-category]');
    const btnSettings = document.getElementById('btnSidebarSettings');
    const btnMovieMode = document.getElementById('btnSidebarMovieMode');

    const setActiveSidebarLink = (targetLink) => {
        document.querySelectorAll('.sidebar-link').forEach(l => {
            l.classList.remove('active');
            l.removeAttribute('aria-current');
        });
        if (targetLink) {
            targetLink.classList.add('active');
            targetLink.setAttribute('aria-current', 'page');
        }
    };

    // Restore last chosen option in sidebar
    let savedOption = 'all';
    try {
        savedOption = localStorage.getItem('app.sidebar:active_option') || 'all';
    } catch (_) {}

    if (savedOption === 'settings') {
        setActiveSidebarLink(btnSettings);
    } else if (savedOption === 'movie-mode') {
        setActiveSidebarLink(btnMovieMode);
    } else {
        State.activeCategory = savedOption;
        let matchedLink = null;
        links.forEach(l => {
            if (l.getAttribute('data-category') === savedOption) {
                matchedLink = l;
            }
        });
        if (!matchedLink) {
            matchedLink = document.querySelector('.sidebar-link[data-category="all"]');
            State.activeCategory = 'all';
        }
        setActiveSidebarLink(matchedLink);
    }

    links.forEach(link => {
        link.addEventListener('click', (e) => {
            e.preventDefault();
            // If a viewer is open (video/image/editor/pdf/audio visualizer/settings), close it first so category switch is visible
            const isVideoOpen = !document.getElementById('contentVideoView')?.classList.contains('d-none');
            const isImageOpen = !document.getElementById('contentImageView')?.classList.contains('d-none');
            const isEditorOpen = !document.getElementById('contentEditorView')?.classList.contains('d-none');
            const isPdfOpen = !document.getElementById('contentPdfView')?.classList.contains('d-none');
            const isAudioVisOpen = !document.getElementById('contentAudioVisualizer')?.classList.contains('d-none');
            if (isVideoOpen || isImageOpen || isEditorOpen || isPdfOpen || isAudioVisOpen) {
                Player.stop();
                ImageViewer.close();
                Editor.close();
                PdfViewer.close();
                if (typeof AudioPlayer !== 'undefined' && AudioPlayer.closeVisualizer) AudioPlayer.closeVisualizer(true);
                // ensure workspace/toolbar visible after closing viewers
                const ws = document.getElementById('workspaceView');
                const tb = document.getElementById('portalToolbar');
                if (ws) ws.classList.remove('d-none');
                if (tb) tb.classList.remove('d-none');
                // also exit fullscreen if active (browser may keep fullscreen on closed element)
                try {
                    if (document.fullscreenElement || document.webkitFullscreenElement) {
                        const exit = document.exitFullscreen || document.webkitExitFullscreen || document.mozCancelFullScreen;
                        if (exit) { const p = exit.call(document); if (p && p.catch) p.catch(() => {}); }
                    }
                } catch {}
            }
            closeSettingsView();
            closeMovieModeView();
            setActiveSidebarLink(link);
            const cat = link.getAttribute('data-category') || 'all';
            State.activeCategory = cat;
            try {
                localStorage.setItem('app.sidebar:active_option', cat);
            } catch (_) {}
            renderActiveTable();
        });
    });

    if (btnSettings) {
        btnSettings.addEventListener('click', (e) => {
            e.preventDefault();
            closeMovieModeView();
            setActiveSidebarLink(btnSettings);
            try {
                localStorage.setItem('app.sidebar:active_option', 'settings');
            } catch (_) {}
            openSettingsView();
        });
    }

    if (btnMovieMode) {
        btnMovieMode.addEventListener('click', (e) => {
            e.preventDefault();
            closeSettingsView();
            setActiveSidebarLink(btnMovieMode);
            try {
                localStorage.setItem('app.sidebar:active_option', 'movie-mode');
            } catch (_) {}
            openMovieModeView();
        });
    }

    const btnCloseMovieMode = document.getElementById('btnCloseMovieMode');
    if (btnCloseMovieMode) {
        const restoreSidebarAfterMovieMode = () => {
            const fallbackCat = State.activeCategory || 'all';
            const catLink = document.querySelector(`.sidebar-link[data-category="${fallbackCat}"]`) || document.querySelector('.sidebar-link[data-category="all"]');
            setActiveSidebarLink(catLink);
            try {
                localStorage.setItem('app.sidebar:active_option', fallbackCat);
            } catch (_) {}
        };
        document.addEventListener('movie-mode:closed', restoreSidebarAfterMovieMode);
    }

    const btnCloseSettings = document.getElementById('btnCloseSettings');
    if (btnCloseSettings) {
        btnCloseSettings.addEventListener('click', () => {
            closeSettingsView();
            const fallbackCat = State.activeCategory || 'all';
            const catLink = document.querySelector(`.sidebar-link[data-category="${fallbackCat}"]`) || document.querySelector('.sidebar-link[data-category="all"]');
            setActiveSidebarLink(catLink);
            try {
                localStorage.setItem('app.sidebar:active_option', fallbackCat);
            } catch (_) {}
        });
    }
}

function setupSidebarToggle(button, sidebar) {
    const compact = window.matchMedia('(max-width: 991px)');
    let desktopCollapsed = false;
    try {
        desktopCollapsed = (localStorage.getItem('app.sidebar:collapsed')
            || localStorage.getItem('pouchstream_sidebar_collapsed')) === 'true';
    } catch (_) {}

    const setCollapsed = (collapsed) => {
        sidebar.classList.toggle('collapsed', collapsed);
        button.setAttribute('aria-expanded', String(!collapsed));
    };
    const reset = () => setCollapsed(compact.matches || desktopCollapsed);
    reset();
    compact.addEventListener('change', reset);

    button.addEventListener('click', () => {
        const collapsed = !sidebar.classList.contains('collapsed');
        setCollapsed(collapsed);
        if (!compact.matches) {
            desktopCollapsed = collapsed;
            try {
                localStorage.setItem('app.sidebar:collapsed', String(collapsed));
            } catch (_) {}
        }
    });
    document.addEventListener('click', (event) => {
        if (!compact.matches || button.contains(event.target)) return;
        if (!sidebar.contains(event.target) || event.target.closest('a, button')) {
            setCollapsed(true);
        }
    });
    document.addEventListener('keydown', (event) => {
        if (event.key === 'Escape' && compact.matches && !sidebar.classList.contains('collapsed')) {
            setCollapsed(true);
            button.focus();
        }
    });
}

function setupToolbar() {
    const searchInput = document.getElementById('searchInput');
    if (searchInput) {
        searchInput.addEventListener('input', (e) => {
            State.filterQuery = e.target.value;
            renderActiveTable();
        });
        setupMobileFilter(searchInput);
    }

    const btnRefresh = document.getElementById('btnToolbarRefresh');
    if (btnRefresh) {
        btnRefresh.addEventListener('click', () => navigateTo(State.currentPath));
    }

    const btnDownloadFolderZip = document.getElementById('btnDownloadFolderZip');
    if (btnDownloadFolderZip) {
        btnDownloadFolderZip.addEventListener('click', () => {
            const folderName = State.meta?.currentName || 'folder';
            const a = document.createElement('a');
            a.href = `/api/zip?path=${encodeURIComponent(State.currentPath || '')}`;
            a.download = `${folderName}.zip`;
            document.body.appendChild(a);
            a.click();
            a.remove();
            UI.showToast('Download ZIP', `Started ZIP download of folder "${folderName}"`, 'success');
        });
    }
}

function setupMobileFilter(input) {
    const filter = input.closest('.filter-flush-container');
    const close = document.getElementById('btnCloseFilter');
    const compact = window.matchMedia('(max-width: 767px)');

    const closeFilter = () => {
        input.blur();
        close.blur();
        input.value = '';
        input.dispatchEvent(new Event('input'));
    };
    // Keep touch browsers from collapsing the filter before the close click fires.
    close.addEventListener('pointerdown', (event) => event.preventDefault());
    close.addEventListener('click', closeFilter);
    filter.addEventListener('keydown', (event) => {
        if (event.key === 'Escape' && compact.matches) {
            event.preventDefault();
            closeFilter();
        }
    });
}

function setupTableSorting() {
    const headers = document.querySelectorAll('.sortable-header[data-sort]');
    headers.forEach(th => {
        const triggerSort = () => {
            const field = th.getAttribute('data-sort');
            State.setSort(field);
            renderActiveTable();
        };
        th.addEventListener('click', triggerSort);
        th.addEventListener('keydown', (e) => {
            if (e.key === 'Enter' || e.key === ' ') {
                e.preventDefault();
                triggerSort();
            }
        });
    });
}

/* Curtain Popover Helper with Opening and 100ms Linear Fade Out Closing Animations */
function toggleCurtain(boxEl, show, restoreFocus = false) {
    const toggleBtn = boxEl && boxEl.id ? document.querySelector(`[aria-controls="${boxEl.id}"]`) : null;
    if (show) {
        boxEl.classList.remove('d-none', 'closing');
        if (toggleBtn) toggleBtn.setAttribute('aria-expanded', 'true');
        const input = boxEl.querySelector('input');
        if (input) {
            input.value = '';
            setTimeout(() => input.focus(), 50);
        }
    } else {
        if (toggleBtn) toggleBtn.setAttribute('aria-expanded', 'false');
        if (boxEl.classList.contains('d-none')) return;
        const hadFocus = boxEl.contains(document.activeElement);
        boxEl.classList.add('closing');
        setTimeout(() => {
            boxEl.classList.add('d-none');
            boxEl.classList.remove('closing');
            if (restoreFocus && hadFocus && toggleBtn) {
                toggleBtn.focus();
            }
        }, 100);
    }
}

function setupInlinePopovers() {
    const btnToggleFolder = document.getElementById('btnToggleNewFolder');
    const curtainFolder = document.getElementById('curtainNewFolder');
    const inputFolder = document.getElementById('inputInlineFolderName');
    const btnCancelFolder = document.getElementById('btnCancelInlineFolder');
    const btnConfirmFolder = document.getElementById('btnConfirmInlineFolder');

    const btnToggleFile = document.getElementById('btnToggleNewFile');
    const curtainFile = document.getElementById('curtainNewFile');
    const inputFile = document.getElementById('inputInlineFileName');
    const btnCancelFile = document.getElementById('btnCancelInlineFile');
    const btnConfirmFile = document.getElementById('btnConfirmInlineFile');

    if (btnToggleFolder && curtainFolder) {
        btnToggleFolder.addEventListener('click', (e) => {
            e.stopPropagation();
            if (curtainFile) toggleCurtain(curtainFile, false);
            const isHidden = curtainFolder.classList.contains('d-none');
            toggleCurtain(curtainFolder, isHidden);
        });

        if (btnCancelFolder) {
            btnCancelFolder.addEventListener('click', () => toggleCurtain(curtainFolder, false, true));
        }

        const handleCreateFolder = async () => {
            if (btnConfirmFolder && btnConfirmFolder.disabled) return;
            const name = (inputFolder ? inputFolder.value : '').trim();
            if (!name) {
                UI.showToast('Validation', 'Please enter a folder name.', 'warning');
                if (inputFolder) inputFolder.focus();
                return;
            }
            if (btnConfirmFolder) btnConfirmFolder.disabled = true;
            try {
                await Api.createFolder(State.currentPath, name);
                toggleCurtain(curtainFolder, false, true);
                UI.showToast('Directory Created', `Created folder "${name}"`, 'success');
                navigateTo(State.currentPath, true);
            } catch (e) {
                UI.showToast('Action Failed', e.message, 'danger');
            } finally {
                if (btnConfirmFolder) btnConfirmFolder.disabled = false;
            }
        };

        if (btnConfirmFolder) btnConfirmFolder.addEventListener('click', handleCreateFolder);
        if (inputFolder) {
            inputFolder.addEventListener('keydown', (e) => {
                if (e.key === 'Enter') handleCreateFolder();
                if (e.key === 'Escape') toggleCurtain(curtainFolder, false, true);
            });
        }
    }

    if (btnToggleFile && curtainFile) {
        btnToggleFile.addEventListener('click', (e) => {
            e.stopPropagation();
            if (curtainFolder) toggleCurtain(curtainFolder, false);
            const isHidden = curtainFile.classList.contains('d-none');
            toggleCurtain(curtainFile, isHidden);
        });

        if (btnCancelFile) {
            btnCancelFile.addEventListener('click', () => toggleCurtain(curtainFile, false, true));
        }

        const handleCreateFile = async () => {
            if (btnConfirmFile && btnConfirmFile.disabled) return;
            const name = (inputFile ? inputFile.value : '').trim();
            if (!name) {
                UI.showToast('Validation', 'Please enter a file name.', 'warning');
                if (inputFile) inputFile.focus();
                return;
            }
            if (btnConfirmFile) btnConfirmFile.disabled = true;
            try {
                await Api.createFile(State.currentPath, name);
                toggleCurtain(curtainFile, false);
                UI.showToast('File Created', `Created file "${name}"`, 'success');
                navigateTo(State.currentPath, true);
                const fullPath = State.currentPath ? `${State.currentPath}/${name}` : name;
                Editor.open(fullPath, name);
            } catch (e) {
                UI.showToast('Action Failed', e.message, 'danger');
            } finally {
                if (btnConfirmFile) btnConfirmFile.disabled = false;
            }
        };

        if (btnConfirmFile) btnConfirmFile.addEventListener('click', handleCreateFile);
        if (inputFile) {
            inputFile.addEventListener('keydown', (e) => {
                if (e.key === 'Enter') handleCreateFile();
                if (e.key === 'Escape') toggleCurtain(curtainFile, false, true);
            });
        }
    }

    // Close curtains on click outside
    document.addEventListener('click', (e) => {
        if (curtainFolder && !curtainFolder.contains(e.target) && (!btnToggleFolder || !btnToggleFolder.contains(e.target))) {
            toggleCurtain(curtainFolder, false);
        }
        if (curtainFile && !curtainFile.contains(e.target) && (!btnToggleFile || !btnToggleFile.contains(e.target))) {
            toggleCurtain(curtainFile, false);
        }
    });
}

function startLivePolling() {
    if (pollTimer) clearInterval(pollTimer);

    const rateStr = localStorage.getItem('app.server:polling_rate');
    const intervalMs = rateStr !== null ? parseInt(rateStr, 10) : 2500;

    if (isNaN(intervalMs) || intervalMs <= 0) {
        return; // Polling disabled
    }

    pollTimer = setInterval(async () => {
        try {
            const res = await Api.poll(State.currentPath);
            if (State.signature !== null && res.signature !== State.signature) {
                // If the user is currently editing / renaming, viewing editor/video/image/settings, or a modal is open, postpone background refresh
                const isEditorOpen = !document.getElementById('contentEditorView')?.classList.contains('d-none');
                const isVideoOpen = !document.getElementById('contentVideoView')?.classList.contains('d-none');
                const isImageOpen = !document.getElementById('contentImageView')?.classList.contains('d-none');
                const isPdfOpen = !document.getElementById('contentPdfView')?.classList.contains('d-none');
                const isAudioVisOpen = !document.getElementById('contentAudioVisualizer')?.classList.contains('d-none');
                const isSettingsOpen = !document.getElementById('contentSettingsView')?.classList.contains('d-none');
                const isModalOpen = !!document.querySelector('.modal.show');
                const isRenaming = !!(getActiveRenameDismiss() || document.querySelector('.inline-rename-input'));

                if (isEditorOpen || isVideoOpen || isImageOpen || isPdfOpen || isAudioVisOpen || isSettingsOpen || isModalOpen || isRenaming || State.selectedPaths.size > 0) {
                    return;
                }
                State.signature = res.signature;
                navigateTo(State.currentPath, true);
            }
        } catch {
            // Background poll failure
        }
    }, intervalMs);
}
