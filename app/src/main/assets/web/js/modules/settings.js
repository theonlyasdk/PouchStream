/**
 * PouchStream Settings Page Module
 * Controls application preferences, theme, font size, video playback preferences, and settings view toggling.
 */
import { Editor } from '../editor.js?v=3';
import { Player } from '../player.js?v=3';
import { ImageViewer } from '../imageViewer.js?v=3';
import { PdfViewer } from '../pdfViewer.js?v=3';
import { AudioPlayer } from '../audioPlayer.js?v=3';
import { initStatsMonitor } from './stats.js?v=3';

let _onPollingRateChange = null;

export function setupSettingsPage(options = {}) {
    _onPollingRateChange = options.onPollingRateChange;
    initStatsMonitor();
    setupFileBrowserView();

    // 1. Live Polling Rate Dropdown
    const selectPolling = document.getElementById('settingPollingRate');
    if (selectPolling) {
        try {
            const savedRate = localStorage.getItem('app.server:polling_rate') || '2500';
            selectPolling.value = savedRate;
        } catch (_) {}

        selectPolling.addEventListener('change', (e) => {
            const rate = e.target.value;
            try {
                localStorage.setItem('app.server:polling_rate', rate);
            } catch (_) {}
            if (_onPollingRateChange) _onPollingRateChange();
        });
    }

    // 2. Editor Theme Dropdown in Settings
    const selectEditorTheme = document.getElementById('settingEditorTheme');
    if (selectEditorTheme) {
        try {
            const savedTheme = localStorage.getItem('editor.monaco:theme') || 'oled-black';
            selectEditorTheme.value = savedTheme;
        } catch (_) {}

        selectEditorTheme.addEventListener('change', (e) => {
            const theme = e.target.value;
            Editor.setTheme(theme);
        });
    }

    // 3. Editor Font Size Dropdown in Settings
    const selectEditorSize = document.getElementById('settingEditorFontSize');
    if (selectEditorSize) {
        try {
            const savedSize = localStorage.getItem('editor.monaco:font_size') || '13';
            selectEditorSize.value = savedSize;
        } catch (_) {}

        selectEditorSize.addEventListener('change', (e) => {
            const size = parseInt(e.target.value, 10);
            if (!isNaN(size)) {
                Editor.setFontSize(size);
            }
        });
    }

    // 4. Video Autoplay Full-Row Button & Switch
    const rowAutoplay = document.getElementById('rowSettingAutoplay');
    const chkAutoplay = document.getElementById('settingAutoplay');
    if (rowAutoplay && chkAutoplay) {
        try {
            const saved = localStorage.getItem('player.video:autoplay');
            if (saved !== null) {
                chkAutoplay.checked = saved === 'true';
            }
        } catch (_) {}

        const updateAutoplay = (val) => {
            chkAutoplay.checked = val;
            try {
                localStorage.setItem('player.video:autoplay', val ? 'true' : 'false');
            } catch (_) {}
        };

        rowAutoplay.addEventListener('click', (e) => {
            if (e.target === chkAutoplay || e.target.closest('label')) return;
            updateAutoplay(!chkAutoplay.checked);
        });

        chkAutoplay.addEventListener('change', (e) => {
            updateAutoplay(e.target.checked);
        });
    }

    // 5. Controls Auto-Hide Full-Row Button & Switch
    const rowAutoHide = document.getElementById('rowSettingControlsAutoHide');
    const chkAutoHide = document.getElementById('settingControlsAutoHide');
    if (rowAutoHide && chkAutoHide) {
        try {
            const saved = localStorage.getItem('player.video:auto_hide_controls');
            if (saved !== null) {
                chkAutoHide.checked = saved === 'true';
            }
        } catch (_) {}

        const updateAutoHide = (val) => {
            chkAutoHide.checked = val;
            try {
                localStorage.setItem('player.video:auto_hide_controls', val ? 'true' : 'false');
            } catch (_) {}
        };

        rowAutoHide.addEventListener('click', (e) => {
            if (e.target === chkAutoHide || e.target.closest('label')) return;
            updateAutoHide(!chkAutoHide.checked);
        });

        chkAutoHide.addEventListener('change', (e) => {
            updateAutoHide(e.target.checked);
        });
    }

    // 6. Double-Click Navigation Full-Row Button & Switch
    const rowDblClickNav = document.getElementById('rowSettingDblClickNav');
    const chkDblClickNav = document.getElementById('settingDblClickNav');
    if (rowDblClickNav && chkDblClickNav) {
        try {
            const saved = localStorage.getItem('ui.nav:double_click_nav');
            if (saved !== null) {
                chkDblClickNav.checked = saved === 'true';
            } else {
                const isTouchOrMobile = (typeof window !== 'undefined') && (
                    window.innerWidth < 768 ||
                    'ontouchstart' in window ||
                    (navigator.maxTouchPoints && navigator.maxTouchPoints > 0)
                );
                chkDblClickNav.checked = !isTouchOrMobile;
            }
        } catch (_) {}

        const updateDblClickNav = (val) => {
            chkDblClickNav.checked = val;
            try {
                localStorage.setItem('ui.nav:double_click_nav', val ? 'true' : 'false');
            } catch (_) {}
        };

        rowDblClickNav.addEventListener('click', (e) => {
            if (e.target === chkDblClickNav || e.target.closest('label')) return;
            updateDblClickNav(!chkDblClickNav.checked);
        });

        chkDblClickNav.addEventListener('change', (e) => {
            updateDblClickNav(e.target.checked);
        });
    }
}

function setupFileBrowserView() {
    const workspace = document.getElementById('workspaceView');
    const select = document.getElementById('settingFileBrowserView');
    if (!workspace || !select) return;
    const compact = window.matchMedia('(max-width: 767px)');
    let preference;
    try {
        const saved = localStorage.getItem('ui.files:view');
        if (saved === 'summary' || saved === 'detailed') {
            preference = saved;
        }
    } catch (_) {}

    const applyView = () => {
        const view = preference || (compact.matches ? 'summary' : 'detailed');
        workspace.dataset.fileView = view;
        select.value = view;
    };
    applyView();
    compact.addEventListener('change', applyView);
    select.addEventListener('change', () => {
        preference = select.value;
        workspace.scrollLeft = 0;
        applyView();
        try {
            localStorage.setItem('ui.files:view', preference);
        } catch (_) {}
    });
}

export function openSettingsView() {
    // Close any viewer and exit fullscreen so Settings is visible (handles video playing case)
    try {
        if (document.fullscreenElement || document.webkitFullscreenElement || document.mozFullScreenElement) {
            const exit = document.exitFullscreen || document.webkitExitFullscreen || document.mozCancelFullScreen;
            if (exit) { const p = exit.call(document); if (p && p.catch) p.catch(() => {}); }
        }
    } catch {}
    Editor.close();
    Player.stop();
    ImageViewer.close();
    PdfViewer.close();
    if (typeof AudioPlayer !== 'undefined' && AudioPlayer.closeVisualizer) AudioPlayer.closeVisualizer(true);

    const workspaceView = document.getElementById('workspaceView');
    const toolbar = document.getElementById('portalToolbar');
    const settingsView = document.getElementById('contentSettingsView');
    const serverAddr = document.getElementById('settingsServerAddress');

    if (serverAddr) serverAddr.textContent = window.location.origin;

    // Sync settings dropdowns with current editor state
    const selectTheme = document.getElementById('settingEditorTheme');
    if (selectTheme && Editor.currentTheme) {
        selectTheme.value = Editor.currentTheme;
    }
    const selectSize = document.getElementById('settingEditorFontSize');
    if (selectSize && Editor.currentFontSize) {
        selectSize.value = Editor.currentFontSize.toString();
    }

    if (workspaceView) workspaceView.classList.add('d-none');
    if (toolbar) toolbar.classList.add('d-none');
    if (settingsView) {
        settingsView.classList.remove('d-none');
        settingsView.classList.add('d-flex');
    }

    const btnSettings = document.getElementById('btnSidebarSettings');
    if (btnSettings) {
        document.querySelectorAll('.sidebar-link').forEach(l => {
            l.classList.remove('active');
            l.removeAttribute('aria-current');
        });
        btnSettings.classList.add('active');
        btnSettings.setAttribute('aria-current', 'page');
    }
}

export function closeSettingsView() {
    const workspaceView = document.getElementById('workspaceView');
    const toolbar = document.getElementById('portalToolbar');
    const settingsView = document.getElementById('contentSettingsView');

    if (settingsView) {
        settingsView.classList.add('d-none');
        settingsView.classList.remove('d-flex');
    }
    if (workspaceView) workspaceView.classList.remove('d-none');
    if (toolbar) toolbar.classList.remove('d-none');
}
