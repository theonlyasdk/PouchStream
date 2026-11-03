/**
 * PouchStream Player Controls & Keyboard Shortcuts Module
 * Handles video toolbar options (loop, fit/fill, snapshot, copy link, file info) and keyboard hotkeys.
 */
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';

export function setupHotkeys(player) {
    window.addEventListener('keydown', (e) => {
        const videoView = document.getElementById('contentVideoView');
        if (!videoView || videoView.classList.contains('d-none')) return;

        // Ignore when typing in inputs/textareas
        if (['INPUT', 'TEXTAREA', 'SELECT'].includes(document.activeElement.tagName)) return;

        const video = player.videoEl;
        if (!video) return;

        switch (e.key.toLowerCase()) {
            case ' ':
            case 'k':
                e.preventDefault();
                if (video.paused) {
                    video.play().catch(() => {});
                    player.flashIndicator('play');
                } else {
                    video.pause();
                    player.flashIndicator('pause');
                }
                break;
            case 'j':
            case 'arrowleft':
                e.preventDefault();
                video.currentTime = Math.max(0, video.currentTime - (e.shiftKey ? 5 : 10));
                player.flashIndicator('play-back');
                break;
            case 'arrowright':
                e.preventDefault();
                video.currentTime = Math.min(video.duration || Infinity, video.currentTime + (e.shiftKey ? 5 : 10));
                player.flashIndicator('play-forward');
                break;
            case 'arrowup':
                e.preventDefault();
                video.volume = Math.min(1, video.volume + 0.1);
                video.muted = false;
                const sliderUp = document.getElementById('videoVolumeSlider');
                if (sliderUp) sliderUp.value = video.volume;
                const pctUp = document.getElementById('lblVideoVolumePercent');
                if (pctUp) pctUp.textContent = `${Math.round(video.volume * 100)}%`;
                try {
                    localStorage.setItem('player.video:volume', video.volume.toString());
                } catch (_) {}
                break;
            case 'arrowdown':
                e.preventDefault();
                video.volume = Math.max(0, video.volume - 0.1);
                const sliderDown = document.getElementById('videoVolumeSlider');
                if (sliderDown) sliderDown.value = video.volume;
                const pctDown = document.getElementById('lblVideoVolumePercent');
                if (pctDown) pctDown.textContent = `${Math.round(video.volume * 100)}%`;
                try {
                    localStorage.setItem('player.video:volume', video.volume.toString());
                } catch (_) {}
                break;
            case 'm':
                e.preventDefault();
                const btnMute = document.getElementById('btnVideoMuteToggle');
                if (btnMute) btnMute.click();
                break;
            case 'c':
                e.preventDefault();
                player.cycleSubtitles();
                break;
            case 'f':
                e.preventDefault();
                player.toggleFullscreen();
                break;
            case 'escape':
                try {
                    const isFsEsc = !!(document.fullscreenElement || document.webkitFullscreenElement || document.mozFullScreenElement);
                    if (isFsEsc) {
                        const exitEsc = document.exitFullscreen || document.webkitExitFullscreen || document.mozCancelFullScreen;
                        if (exitEsc) {
                            const p = exitEsc.call(document);
                            if (p && p.catch) p.catch(() => {});
                        }
                    }
                } catch (_) {}
                break;
        }
    });
}

export function setupPlayerOptions(player) {
    const video = player.videoEl;
    if (!video) return;

    // Topbar Option 1: Loop Toggle
    const btnLoop = document.getElementById('btnVideoLoopToggle');
    const iconLoop = document.getElementById('iconVideoLoop');
    const lblLoop = document.getElementById('lblVideoLoop');
    if (iconLoop) iconLoop.style.color = video.loop ? '#0d6efd' : '';
    if (lblLoop) lblLoop.textContent = video.loop ? 'Loop: On' : 'Loop: Off';

    if (btnLoop) {
        btnLoop.addEventListener('click', () => {
            video.loop = !video.loop;
            if (iconLoop) iconLoop.style.color = video.loop ? '#0d6efd' : '';
            if (lblLoop) lblLoop.textContent = video.loop ? 'Loop: On' : 'Loop: Off';
            try {
                localStorage.setItem('player.video:loop', video.loop ? 'true' : 'false');
            } catch (_) {}
            player.flashIndicator(video.loop ? 'repeat' : 'arrow-forward');
        });
    }

    // Topbar Option 2: Aspect Ratio Fit / Fill Mode
    const btnFit = document.getElementById('btnVideoFitToggle');
    const lblFit = document.getElementById('lblVideoFit');
    if (btnFit) {
        btnFit.addEventListener('click', () => {
            player.fitModeIndex = (player.fitModeIndex + 1) % player.fitModes.length;
            const mode = player.fitModes[player.fitModeIndex];
            video.style.objectFit = mode.style;
            if (lblFit) lblFit.textContent = mode.label;
            player.flashIndicator('crop');
        });
    }

    // Topbar Option 3: Screenshot / Snapshot Frame
    const btnSnapshot = document.getElementById('btnVideoSnapshot');
    if (btnSnapshot) {
        btnSnapshot.addEventListener('click', () => {
            if (!video.videoWidth || !video.videoHeight) return;
            const canvas = document.createElement('canvas');
            canvas.width = video.videoWidth;
            canvas.height = video.videoHeight;
            const ctx = canvas.getContext('2d');
            ctx.drawImage(video, 0, 0, canvas.width, canvas.height);

            const currentSec = Math.floor(video.currentTime || 0);
            const baseName = (player.currentName || 'frame').replace(/\.[^/.]+$/, '');
            const fileName = `${baseName}_frame_${currentSec}s.png`;

            const link = document.createElement('a');
            link.download = fileName;
            link.href = canvas.toDataURL('image/png');
            link.click();
            player.flashIndicator('camera');
        });
    }

    // Topbar Option 4: Copy Stream Link
    const btnCopyLink = document.getElementById('btnVideoCopyLink');
    const iconCopyLink = document.getElementById('iconVideoCopyLink');
    if (btnCopyLink) {
        btnCopyLink.addEventListener('click', () => {
            const streamUrl = `${window.location.origin}/api/stream?path=${encodeURIComponent(player.currentPath || '')}`;
            navigator.clipboard.writeText(streamUrl).then(() => {
                if (iconCopyLink) {
                    iconCopyLink.setAttribute('name', 'checkmark-outline');
                    setTimeout(() => iconCopyLink.setAttribute('name', 'link'), 1500);
                }
                player.flashIndicator('link');
            }).catch(() => {});
        });
    }

    // Topbar Option 5: Video Info / Stats Modal (Specific File Details)
    const btnInfo = document.getElementById('btnVideoInfo');
    if (btnInfo) {
        btnInfo.addEventListener('click', () => {
            const modal = document.getElementById('propertiesModal');
            if (!modal) return;

            const propTitleText = document.getElementById('propTitleText');
            const propTypeIcon = document.getElementById('propTypeIcon');
            const propName = document.getElementById('propName');
            const propTypeDesc = document.getElementById('propTypeDesc');
            const propLocation = document.getElementById('propLocation');
            const propSize = document.getElementById('propSize');
            const propContains = document.getElementById('propContains');
            const propModified = document.getElementById('propModified');

            const fileItem = State.items.find(i => i.path === player.currentPath);
            const ext = player.currentName ? (player.currentName.split('.').pop() || '').toUpperCase() : 'VIDEO';
            const res = video.videoWidth ? `${video.videoWidth} × ${video.videoHeight}` : 'Dynamic Stream';
            const durationStr = player.formatTime(video.duration || 0);
            const currentPosStr = player.formatTime(video.currentTime || 0);
            const sizeStr = fileItem ? `${UI.formatBytes(fileItem.size)} (${fileItem.size.toLocaleString()} bytes)` : 'Streaming Resource';
            const modifiedStr = fileItem ? UI.formatDate(fileItem.lastModified) : '—';
            const parentDir = player.currentPath && player.currentPath.includes('/') ? player.currentPath.substring(0, player.currentPath.lastIndexOf('/')) : '/ (Root)';

            let codecInfo = fileItem && fileItem.mimeType ? fileItem.mimeType : `video/${ext.toLowerCase()}`;
            if (video.videoWidth >= 3840) codecInfo += ' (4K UHD)';
            else if (video.videoWidth >= 1920) codecInfo += ' (1080p FHD)';
            else if (video.videoWidth >= 1280) codecInfo += ' (720p HD)';

            if (propTitleText) propTitleText.textContent = 'Video Stream Information';
            if (propTypeIcon) {
                propTypeIcon.setAttribute('name', 'videocam');
                propTypeIcon.style.color = '#38bdf8';
            }
            if (propName) propName.textContent = player.currentName || 'Current Stream';
            if (propTypeDesc) propTypeDesc.textContent = `${ext} Video (${codecInfo})`;
            if (propLocation) propLocation.textContent = parentDir;
            if (propSize) propSize.textContent = sizeStr;
            if (propContains) {
                const parentRow = propContains.closest('tr');
                if (parentRow) parentRow.classList.remove('d-none');
                const label = parentRow ? parentRow.querySelector('th') : null;
                if (label) label.textContent = 'Resolution';
                propContains.textContent = `${res} • Position: ${currentPosStr} / ${durationStr}`;
            }
            if (propModified) propModified.textContent = modifiedStr;

            const modalInstance = new window.bootstrap.Modal(modal);
            modalInstance.show();
        });
    }
}
