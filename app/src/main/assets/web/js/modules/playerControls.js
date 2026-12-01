/**
 * PouchStream Player Controls & Keyboard Shortcuts Module
 * Handles video toolbar options (loop, fit/fill, snapshot, copy link, file info) and keyboard hotkeys.
 */
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';

function setupBottomSheetSwipe(sheet) {
    const header = sheet?.querySelector('.sheet-header');
    if (!header || header.dataset.swipeBound === 'true') return;
    header.dataset.swipeBound = 'true';

    let pointerId = null;
    let startY = 0;
    let lastY = 0;
    let lastTime = 0;
    let velocityY = 0;
    let deltaY = 0;
    let closeTimer = null;

    const resetSheet = () => {
        clearTimeout(closeTimer);
        closeTimer = null;
        pointerId = null;
        deltaY = 0;
        velocityY = 0;
        sheet.classList.remove('is-dragging');
        sheet.style.transform = '';
    };

    header.addEventListener('pointerdown', (event) => {
        if (!sheet.open || event.button !== 0) return;
        if (event.target.closest('button, a, input, select, textarea')) return;

        clearTimeout(closeTimer);
        pointerId = event.pointerId;
        startY = event.clientY;
        lastY = startY;
        lastTime = performance.now();
        velocityY = 0;
        deltaY = 0;

        sheet.classList.add('is-dragging');
        try { header.setPointerCapture(pointerId); } catch (_) {}
    });

    header.addEventListener('pointermove', (event) => {
        if (pointerId !== event.pointerId) return;
        const now = performance.now();
        const dt = Math.max(1, now - lastTime);
        velocityY = (event.clientY - lastY) / dt;
        lastY = event.clientY;
        lastTime = now;

        const rawDelta = event.clientY - startY;
        deltaY = rawDelta < 0 ? rawDelta * 0.15 : rawDelta;
        sheet.style.transform = `translateY(${deltaY}px)`;
    });

    const finishDrag = (event) => {
        if (pointerId !== event.pointerId) return;
        try { header.releasePointerCapture(pointerId); } catch (_) {}
        pointerId = null;
        sheet.classList.remove('is-dragging');

        const threshold = Math.min(120, sheet.offsetHeight * 0.35);
        if (deltaY > threshold || velocityY > 0.45) {
            const onEnd = () => {
                sheet.removeEventListener('transitionend', onEnd);
                clearTimeout(closeTimer);
                sheet.style.transform = '';
                if (sheet.open) sheet.close();
            };
            sheet.addEventListener('transitionend', onEnd, { once: true });
            sheet.style.transform = `translateY(${Math.max(sheet.offsetHeight, 200)}px)`;
            closeTimer = setTimeout(onEnd, 260);
        } else {
            sheet.style.transform = '';
        }
        deltaY = 0;
        velocityY = 0;
    };

    header.addEventListener('pointerup', finishDrag);
    header.addEventListener('pointercancel', finishDrag);
    sheet.addEventListener('close', resetSheet);
}

export function setupCompactVideoOptions() {
    const trigger = document.getElementById('btnVideoOptions');
    const sheet = document.getElementById('videoOptionsSheet');
    const list = document.getElementById('videoOptionsList');
    const compact = window.matchMedia('(max-width: 767px)');
    const options = Array.from(document.querySelectorAll('[data-video-option]'), (node) => {
        const originalPosition = document.createComment('Video option position');
        node.before(originalPosition);
        return { node, originalPosition };
    });
    const hideDropdowns = () => {
        list.querySelectorAll('[data-bs-toggle="dropdown"].show').forEach((button) => {
            window.bootstrap.Dropdown.getInstance(button)?.hide();
        });
    };
    const updateLayout = () => {
        trigger.classList.toggle('d-none', !compact.matches);
        hideDropdowns();
        if (!compact.matches) sheet.close();
        for (const { node, originalPosition } of options) {
            if (compact.matches) list.append(node);
            else originalPosition.after(node);
        }
    };
    trigger.addEventListener('click', () => sheet.showModal());
    sheet.addEventListener('close', hideDropdowns);
    sheet.addEventListener('keydown', (event) => event.stopPropagation());
    sheet.addEventListener('click', (event) => {
        if (event.target === sheet) sheet.close();
    });
    list.addEventListener('click', (event) => {
        if (event.target.closest('#btnVideoInfo, #btnVideoPiP, #btnVideoDownload, #btnVideoCopyLink, #btnVideoSnapshot')) {
            sheet.close();
        }
    }, true);
    compact.addEventListener('change', updateLayout);
    updateLayout();
    document.querySelectorAll('.portal-bottom-sheet').forEach(setupBottomSheetSwipe);
}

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
            if (!video.videoWidth || !video.videoHeight) {
                UI.showToast('Snapshot', 'Video frame not ready yet', 'warning');
                return;
            }
            try {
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
                UI.showToast('Snapshot Saved', fileName, 'success');
            } catch (err) {
                UI.showToast('Snapshot Error', err?.message || 'Unable to capture frame', 'danger');
            }
        });
    }

    // Topbar Option 4: Copy Stream Link
    const btnCopyLink = document.getElementById('btnVideoCopyLink');
    const iconCopyLink = document.getElementById('iconVideoCopyLink');
    if (btnCopyLink) {
        const markCopied = () => {
            if (iconCopyLink) {
                iconCopyLink.setAttribute('name', 'checkmark-outline');
                setTimeout(() => iconCopyLink.setAttribute('name', 'link'), 1500);
            }
            player.flashIndicator('link');
            UI.showToast('Copied', 'Stream link copied to clipboard', 'success');
        };
        const fallbackCopy = (text) => {
            const ta = document.createElement('textarea');
            ta.value = text;
            ta.setAttribute('readonly', '');
            ta.style.position = 'fixed';
            ta.style.opacity = '0';
            document.body.appendChild(ta);
            ta.select();
            const ok = document.execCommand('copy');
            ta.remove();
            if (!ok) throw new Error('Copy command failed');
        };
        btnCopyLink.addEventListener('click', () => {
            const streamUrl = `${window.location.origin}/api/stream?path=${encodeURIComponent(player.currentPath || '')}`;
            if (navigator.clipboard && navigator.clipboard.writeText) {
                navigator.clipboard.writeText(streamUrl).then(markCopied).catch(() => {
                    try {
                        fallbackCopy(streamUrl);
                        markCopied();
                    } catch (_) {
                        UI.showToast('Copy Failed', 'Clipboard unavailable on this origin', 'danger');
                    }
                });
            } else {
                try {
                    fallbackCopy(streamUrl);
                    markCopied();
                } catch (_) {
                    UI.showToast('Copy Failed', 'Clipboard unavailable on this origin', 'danger');
                }
            }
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
