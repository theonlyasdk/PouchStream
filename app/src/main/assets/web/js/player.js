import { SubtitlesManager } from './modules/subtitles.js?v=3';
import { Metadata } from './modules/metadata.js?v=3';
import { setupCompactVideoOptions, setupHotkeys, setupPlayerOptions } from './modules/playerControls.js?v=3';
/**
 * PouchStream Custom Video Player Component Module
 */
import { Api } from './api.js?v=3';
import { State } from './state.js?v=3';
import { UI } from './ui.js?v=3';
import { PlayerSync } from './sync.js?v=3';

export const Player = {
    onCloseCallback: null,
    videoEl: null,
    previousFocus: null,
    isScrubbing: false,
    lastVolume: 1,
    controlsTimeout: null,
    currentPath: null,
    currentName: null,
    currentDisplayTitle: null,
    fitModeIndex: 0,
    fitModes: [
        { label: 'Fit', style: 'contain' },
        { label: 'Fill', style: 'cover' },
        { label: 'Stretch', style: 'fill' }
    ],
    currentSubTrackId: 'off',
    currentAudioTrackId: 'default',
    activeBlobUrls: [],
    availableSubtitles: [],
    customTracks: [],

    // ---- Persistence helpers (localStorage) ----
    getSubtitleMap() {
        try { return JSON.parse(localStorage.getItem('player.video:subtitle_map') || '{}'); } catch { return {}; }
    },
    saveSubtitleSelection(path, trackId) {
        try {
            const map = this.getSubtitleMap();
            if (path) map[path] = trackId;
            // also keep a global fallback for next video if no per-file pref
            localStorage.setItem('player.video:subtitle_map', JSON.stringify(map));
            localStorage.setItem('player.video:last_subtitle', trackId);
        } catch {}
    },
    getSavedSubtitle(path) {
        try {
            const map = this.getSubtitleMap();
            if (path && map[path]) return map[path];
            return localStorage.getItem('player.video:last_subtitle') || null;
        } catch { return null; }
    },
    getAudioMap() {
        try { return JSON.parse(localStorage.getItem('player.video:audio_map') || '{}'); } catch { return {}; }
    },
    saveAudioSelection(path, trackId) {
        try {
            const map = this.getAudioMap();
            if (path) map[path] = trackId;
            localStorage.setItem('player.video:audio_map', JSON.stringify(map));
            localStorage.setItem('player.video:last_audio', trackId);
        } catch {}
    },
    getSavedAudio(path) {
        try {
            const map = this.getAudioMap();
            if (path && map[path]) return map[path];
            return localStorage.getItem('player.video:last_audio') || null;
        } catch { return null; }
    },

    formatTime(seconds) {
        if (isNaN(seconds) || seconds < 0) return '0:00';
        const s = Math.floor(seconds);
        const mins = Math.floor(s / 60);
        const secs = s % 60;
        const hrs = Math.floor(mins / 60);
        const remMins = mins % 60;

        if (hrs > 0) {
            return `${hrs}:${String(remMins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
        }
        return `${mins}:${String(secs).padStart(2, '0')}`;
    },

    /**
     * The phone and the portal disagree about this file's position. Loading is
     * parked until the viewer picks a side; the choice is written through the
     * server so both players resume from the same spot.
     */
    showSyncConflict(path, conflict, onResolved) {
        document.querySelector('.sync-conflict-modal')?.remove();
        const name = String(path || '').split('/').pop();
        const webTime = this.formatTime(Number(conflict.web || 0) / 1000);
        const phoneTime = this.formatTime(Number(conflict.phone || 0) / 1000);

        const modalEl = document.createElement('div');
        modalEl.className = 'modal fade sync-conflict-modal';
        modalEl.id = 'syncConflictModal';
        modalEl.tabIndex = -1;
        modalEl.setAttribute('aria-labelledby', 'syncConflictTitle');
        modalEl.setAttribute('aria-hidden', 'true');
        modalEl.innerHTML = `
            <div class="modal-dialog modal-dialog-centered sync-conflict-dialog">
                <div class="modal-content sync-conflict-card">
                    <h5 id="syncConflictTitle">Playback progress differs</h5>
                    <div class="sync-conflict-meta">
                        <ion-icon name="videocam-outline" class="sync-conflict-meta-icon"></ion-icon>
                        <div class="sync-conflict-meta-text">
                            <p class="sync-conflict-filename text-truncate" title="${UI.escapeHtml(name)}">${UI.escapeHtml(name)}</p>
                            <p class="sync-conflict-desc">Select position to keep. Both portal and app will resume from this point.</p>
                        </div>
                    </div>
                    <button type="button" class="btn btn-outline-info w-100 text-start sync-conflict-choice" data-sync-choice="web">
                        <ion-icon name="desktop-outline" class="sync-conflict-choice-icon"></ion-icon>
                        <span class="sync-conflict-choice-label">Use web progress</span>
                        <span class="sync-conflict-choice-time">${webTime}</span>
                    </button>
                    <button type="button" class="btn btn-outline-info w-100 text-start sync-conflict-choice" data-sync-choice="phone">
                        <ion-icon name="phone-portrait-outline" class="sync-conflict-choice-icon"></ion-icon>
                        <span class="sync-conflict-choice-label">Use app progress</span>
                        <span class="sync-conflict-choice-time">${phoneTime}</span>
                    </button>
                </div>
            </div>`;
        document.body.appendChild(modalEl);

        const BootstrapModal = window.bootstrap && window.bootstrap.Modal;
        if (!BootstrapModal) {
            modalEl.remove();
            onResolved();
            return;
        }
        const modal = BootstrapModal.getOrCreateInstance(modalEl, { backdrop: 'static', keyboard: false });

        modalEl.querySelectorAll('[data-sync-choice]').forEach(btn => {
            btn.addEventListener('click', async () => {
                modalEl.querySelectorAll('[data-sync-choice]').forEach(b => { b.disabled = true; });
                await PlayerSync.resolveConflict(path, btn.getAttribute('data-sync-choice'));
                modal.hide();
                onResolved();
            });
        });

        modalEl.addEventListener('hidden.bs.modal', () => {
            modal.dispose();
            modalEl.remove();
        }, { once: true });

        modal.show();
    },

    init(onClose) {
        this.onCloseCallback = onClose;
        this.videoEl = document.getElementById('videoPlayer');
        if (!this.videoEl) return;

        SubtitlesManager.setPlayer(this);
        this.setupEventListeners();
        this.setupSubtitleFileInput();
        setupPlayerOptions(this);
        setupCompactVideoOptions();
        setupHotkeys(this);

        // Portal mirrors the synced appearance; flush watch state on unload
        PlayerSync.pullAppearance();
        window.addEventListener('beforeunload', () => PlayerSync.flushBeacon());
    },

    setupEventListeners() {
        const video = this.videoEl;
        const btnClose = document.getElementById('btnCloseVideo');
        const btnPlayPause = document.getElementById('btnVideoPlayPause');
        const iconPlayPause = document.getElementById('iconVideoPlayPause');
        const btnSkipBack = document.getElementById('btnVideoSkipBack');
        const btnSkipForward = document.getElementById('btnVideoSkipForward');
        const iconVolume = document.getElementById('iconVideoVolume');
        const iconVolumePopup = document.getElementById('iconVideoVolumePopup');
        const btnMuteToggle = document.getElementById('btnVideoMuteToggle');
        const volumeSlider = document.getElementById('videoVolumeSlider');
        const lblVolumePercent = document.getElementById('lblVideoVolumePercent');
        const speedItems = document.querySelectorAll('[data-speed]');
        const speedLabel = document.getElementById('videoSpeedLabel');
        const btnPiP = document.getElementById('btnVideoPiP');
        const btnFullscreen = document.getElementById('btnVideoFullscreen');
        const videoStage = document.getElementById('videoStage');
        const bufferSpinner = document.getElementById('videoBufferSpinner');
        const subOverlay = document.getElementById('videoSubtitleOverlay');
        const progressContainer = document.getElementById('videoProgressContainer');
        const playedBar = document.getElementById('videoProgressPlayed');
        const bufferedBar = document.getElementById('videoProgressBuffered');
        const thumb = document.getElementById('videoProgressThumb');
        const currentTimeLabel = document.getElementById('videoCurrentTime');
        const durationLabel = document.getElementById('videoDuration');

        if (btnClose) {
            btnClose.addEventListener('click', () => {
                this.stop();
                if (this.onCloseCallback) this.onCloseCallback();
            });
        }

        // Toggle Play/Pause on Video click or button
        const togglePlay = () => {
            if (video.paused || video.ended) {
                video.play().catch(() => {});
                this.flashIndicator('play');
            } else {
                video.pause();
                this.flashIndicator('pause');
            }
        };

        // Fullscreen controls — robust for any video size / subtitles: paused = always visible, playing = hide both after 1s idle, show on move
        const controlsBar = document.getElementById('videoControlsBar');
        const topBar = document.getElementById('videoTopBar');
        const optionsSheet = document.getElementById('videoOptionsSheet');
        const getIsFullscreen = () => {
            const fsEl = document.fullscreenElement || document.webkitFullscreenElement || document.mozFullScreenElement;
            if (fsEl) return true;
            const view = document.getElementById('contentVideoView');
            return !!(view && view.classList.contains('is-fullscreen'));
        };
        const showControls = () => {
            // Always reveal immediately on any interaction (works for large videos & with subtitles)
            if (controlsBar) controlsBar.classList.remove('controls-hidden');
            if (topBar) topBar.classList.remove('controls-hidden');
            const subOverlay = document.getElementById('videoSubtitleOverlay');
            if (subOverlay) subOverlay.classList.remove('controls-hidden-pos');
            clearTimeout(this.controlsTimeout);
            // Fullscreen paused/ended → keep controls always visible (no timeout at all)
            const isFs = getIsFullscreen();
            if (isFs && (video.paused || video.ended)) {
                // console.log('[PouchStream v2.2] fs paused -> always show');
                return;
            }
            const isAutoHideEnabled = localStorage.getItem('player.video:auto_hide_controls') !== 'false';
            // In fullscreen playing → always hide both bars after 1s (ignore setting per spec, works for large files)
            // Outside fullscreen: respect setting, bottom only
            const shouldHide = isFs ? (!video.paused && !video.ended) : (isAutoHideEnabled && !video.paused && !video.ended);
            if (shouldHide) {
                const isFsAtSchedule = isFs;
                this.controlsTimeout = setTimeout(() => {
                    // Never hide while scrubbing or dropdown open (e.g. subtitles menu)
                    const openDropdown = (controlsBar ? controlsBar.querySelector('.dropdown-menu.show') : null) || (topBar ? topBar.querySelector('.dropdown-menu.show') : null);
                    if (this.isScrubbing || openDropdown || optionsSheet?.open) return;
                    if (controlsBar) controlsBar.classList.add('controls-hidden');
                    // Top bar must hide together with bottom in fullscreen — use captured + live check for robustness
                    if (topBar && (isFsAtSchedule || getIsFullscreen())) topBar.classList.add('controls-hidden');
                    const so = document.getElementById('videoSubtitleOverlay');
                    if (so) so.classList.add('controls-hidden-pos');
                }, 1000);
            }
        };
        optionsSheet?.addEventListener('close', () => {
            if (this.currentPath) showControls();
        });

        if (videoStage) {
            videoStage.addEventListener('mousemove', showControls);
            videoStage.addEventListener('touchstart', showControls, { passive: true });
        }
        if (controlsBar) {
            controlsBar.addEventListener('mouseenter', showControls);
            controlsBar.addEventListener('mousemove', showControls);
        }
        if (topBar) {
            topBar.addEventListener('mouseenter', showControls);
            topBar.addEventListener('mousemove', showControls);
        }

        if (btnPlayPause) btnPlayPause.addEventListener('click', () => {
            togglePlay();
            showControls();
        });
        if (videoStage) {
            videoStage.addEventListener('click', (e) => {
                // Ignore clicks on controls or indicator
                if (e.target.closest('#videoControlsBar') || e.target.closest('#videoTopBar') || e.target.closest('.dropdown-menu')) return;
                togglePlay();
                showControls();
            });
            videoStage.addEventListener('dblclick', (e) => {
                if (e.target.closest('#videoControlsBar') || e.target.closest('#videoTopBar') || e.target.closest('.dropdown-menu')) return;
                this.toggleFullscreen();
                showControls();
            });
        }

        // Video State changes
        video.addEventListener('play', () => {
            if (iconPlayPause) iconPlayPause.setAttribute('name', 'pause');
            if (bufferSpinner) bufferSpinner.classList.add('d-none');
            showControls();
        });

        video.addEventListener('pause', () => {
            if (iconPlayPause) iconPlayPause.setAttribute('name', 'play');
            if (bufferSpinner) bufferSpinner.classList.add('d-none');
            if (controlsBar) controlsBar.classList.remove('controls-hidden');
            if (topBar) topBar.classList.remove('controls-hidden');
            if (subOverlay) subOverlay.classList.remove('controls-hidden-pos');
            clearTimeout(this.controlsTimeout);
        });

        video.addEventListener('ended', () => {
            if (iconPlayPause) iconPlayPause.setAttribute('name', 'play');
            if (bufferSpinner) bufferSpinner.classList.add('d-none');
            this.flashIndicator('reload');
        });

        // Buffering / Loading State Listeners
        video.addEventListener('waiting', () => {
            if (bufferSpinner) bufferSpinner.classList.remove('d-none');
        });

        video.addEventListener('seeking', () => {
            if (bufferSpinner) bufferSpinner.classList.remove('d-none');
        });

        video.addEventListener('seeked', () => {
            if (bufferSpinner) bufferSpinner.classList.add('d-none');
        });

        video.addEventListener('playing', () => {
            if (bufferSpinner) bufferSpinner.classList.add('d-none');
        });

        video.addEventListener('canplay', () => {
            if (bufferSpinner) bufferSpinner.classList.add('d-none');
        });

        video.addEventListener('error', () => {
            if (bufferSpinner) bufferSpinner.classList.add('d-none');
            const err = video.error;
            let msg = 'An error occurred during video playback.';
            if (err) {
                switch (err.code) {
                    case 1: msg = 'Playback aborted by user.'; break;
                    case 2: msg = 'Network error while loading video.'; break;
                    case 3: msg = 'Video decoding failed or format is unsupported.'; break;
                    case 4: msg = 'Video format or MIME type not supported by browser.'; break;
                }
            }
            UI.showToast('Playback Error', msg, 'danger');
        });

        // Restore saved loop setting
        try {
            const savedLoop = localStorage.getItem('player.video:loop');
            if (savedLoop !== null) {
                video.loop = savedLoop === 'true';
            }
        } catch (_) {}

        // Restore saved volume
        try {
            const savedVol = localStorage.getItem('player.video:volume');
            if (savedVol !== null) {
                const v = parseFloat(savedVol);
                if (!isNaN(v) && v >= 0 && v <= 1) {
                    video.volume = v;
                    video.muted = v === 0;
                    this.lastVolume = v > 0 ? v : 1;
                    if (volumeSlider) volumeSlider.value = v;
                }
            }
        } catch (_) {}
        updateVolumeIcon();

        // Save seek position helper
        const saveCurrentSeek = () => {
            if (!this.currentPath || isNaN(video.currentTime) || !video.duration) return;
            try {
                let positions = {};
                try {
                    positions = JSON.parse(localStorage.getItem('player.video:seek_positions') || '{}');
                } catch (_) {}
                const path = this.currentPath;
                const nearEnd = video.currentTime >= video.duration - 5;
                if (nearEnd) {
                    // Fully watched → drop the local resume point and mark it watched server-side
                    delete positions[path];
                    localStorage.setItem('player.video:seek_positions', JSON.stringify(positions));
                    PlayerSync.pushWatchState(path, video.duration, video.duration, false);
                } else if (video.currentTime > 3) {
                    positions[path] = video.currentTime;
                    localStorage.setItem('player.video:seek_positions', JSON.stringify(positions));
                    // Sync to the phone player through the server (throttled inside PlayerSync)
                    PlayerSync.pushWatchState(path, video.currentTime, video.duration, false);
                } else if (path in positions) {
                    // Just started (< 3s): drop a stale local resume point, but never
                    // mark the video watched — timeupdate fires fractions of a second
                    // after play(), long before any real viewing happened.
                    delete positions[path];
                    localStorage.setItem('player.video:seek_positions', JSON.stringify(positions));
                }
            } catch (_) {}
        };

        // Time updates
        video.addEventListener('timeupdate', () => {
            if (this.isScrubbing) return;
            const cur = video.currentTime || 0;
            const dur = video.duration || 0;
            if (currentTimeLabel) currentTimeLabel.textContent = this.formatTime(cur);

            if (dur > 0) {
                const pct = (cur / dur) * 100;
                if (playedBar) playedBar.style.width = `${pct}%`;
                if (thumb) thumb.style.left = `${pct}%`;
                if (progressContainer) {
                    progressContainer.setAttribute('aria-valuenow', String(Math.round(pct)));
                    progressContainer.setAttribute('aria-valuetext', `${this.formatTime(cur)} of ${this.formatTime(dur)}`);
                }
            }
            this.renderActiveSubtitleCue();
            saveCurrentSeek();
        });

        video.addEventListener('pause', () => {
            saveCurrentSeek();
            // Hard push so the phone picks up the new resume point immediately
            PlayerSync.pushWatchState(this.currentPath, video.currentTime, video.duration, true);
        });

        video.addEventListener('ended', () => {
            PlayerSync.pushWatchState(this.currentPath, video.duration, video.duration, true);
        });

        video.addEventListener('durationchange', () => {
            if (durationLabel) durationLabel.textContent = this.formatTime(video.duration || 0);
        });

        video.addEventListener('loadedmetadata', () => {
            if (durationLabel) durationLabel.textContent = this.formatTime(video.duration || 0);

            // Restore saved seek position for current video
            if (this.currentPath) {
                try {
                    const positions = JSON.parse(localStorage.getItem('player.video:seek_positions') || '{}');
                    const savedPos = positions[this.currentPath];
                    if (typeof savedPos === 'number' && savedPos > 0 && savedPos < (video.duration || Infinity)) {
                        video.currentTime = savedPos;
                    }
                } catch (_) {}
            }
        });

        video.addEventListener('progress', () => {
            if (video.buffered.length > 0 && video.duration > 0) {
                const bufferedEnd = video.buffered.end(video.buffered.length - 1);
                const pct = (bufferedEnd / video.duration) * 100;
                if (bufferedBar) bufferedBar.style.width = `${pct}%`;
            }
        });

        // Skip buttons
        if (btnSkipBack) {
            btnSkipBack.addEventListener('click', () => {
                video.currentTime = Math.max(0, video.currentTime - 10);
                this.flashIndicator('play-back');
            });
        }

        if (btnSkipForward) {
            btnSkipForward.addEventListener('click', () => {
                video.currentTime = Math.min(video.duration || Infinity, video.currentTime + 10);
                this.flashIndicator('play-forward');
            });
        }

        // Volume & Mute Controller
        function updateVolumeIcon() {
            let iconName = 'volume-high';
            if (video.muted || video.volume === 0) {
                iconName = 'volume-mute';
            } else if (video.volume < 0.5) {
                iconName = 'volume-low';
            }
            if (iconVolume) iconVolume.setAttribute('name', iconName);
            if (iconVolumePopup) iconVolumePopup.setAttribute('name', iconName);

            const pct = Math.round((video.muted ? 0 : video.volume) * 100);
            if (lblVolumePercent) lblVolumePercent.textContent = `${pct}%`;
        }

        const toggleMute = () => {
            if (video.muted) {
                video.muted = false;
                video.volume = this.lastVolume > 0 ? this.lastVolume : 1;
                if (volumeSlider) volumeSlider.value = video.volume;
            } else {
                this.lastVolume = video.volume;
                video.muted = true;
                if (volumeSlider) volumeSlider.value = 0;
            }
            updateVolumeIcon();
            try {
                localStorage.setItem('player.video:volume', (video.muted ? 0 : video.volume).toString());
            } catch (_) {}
        };

        if (btnMuteToggle) btnMuteToggle.addEventListener('click', toggleMute);

        if (volumeSlider) {
            volumeSlider.addEventListener('input', (e) => {
                const val = parseFloat(e.target.value);
                video.volume = val;
                video.muted = val === 0;
                this.lastVolume = val > 0 ? val : this.lastVolume;
                updateVolumeIcon();
                try {
                    localStorage.setItem('player.video:volume', val.toString());
                } catch (_) {}
            });
        }

        // Scrubber / Progress dragging & seeking (mouse, touch, and keyboard)
        if (progressContainer) {
            progressContainer.setAttribute('role', 'slider');
            progressContainer.setAttribute('tabindex', '0');
            progressContainer.setAttribute('aria-label', 'Seek video');
            progressContainer.setAttribute('aria-valuemin', '0');
            progressContainer.setAttribute('aria-valuemax', '100');
            progressContainer.setAttribute('aria-valuenow', '0');

            const getClientX = (e) => {
                if (e.touches && e.touches.length > 0) return e.touches[0].clientX;
                if (e.changedTouches && e.changedTouches.length > 0) return e.changedTouches[0].clientX;
                return e.clientX;
            };

            const seek = (e) => {
                const rect = progressContainer.getBoundingClientRect();
                if (!rect.width) return;
                const pos = Math.max(0, Math.min(1, (getClientX(e) - rect.left) / rect.width));
                if (video.duration) {
                    video.currentTime = pos * video.duration;
                }
                const pct = pos * 100;
                if (playedBar) playedBar.style.width = `${pct}%`;
                if (thumb) thumb.style.left = `${pct}%`;
                progressContainer.setAttribute('aria-valuenow', String(Math.round(pct)));
                if (video.duration) {
                    progressContainer.setAttribute('aria-valuetext', `${this.formatTime(video.currentTime)} of ${this.formatTime(video.duration)}`);
                }
            };

            progressContainer.addEventListener('keydown', (e) => {
                if (!video.duration) return;
                if (e.key === 'ArrowLeft') {
                    e.preventDefault();
                    video.currentTime = Math.max(0, video.currentTime - 5);
                } else if (e.key === 'ArrowRight') {
                    e.preventDefault();
                    video.currentTime = Math.min(video.duration, video.currentTime + 5);
                } else if (e.key === 'Home') {
                    e.preventDefault();
                    video.currentTime = 0;
                } else if (e.key === 'End') {
                    e.preventDefault();
                    video.currentTime = video.duration;
                }
            });

            progressContainer.addEventListener('mousedown', (e) => {
                this.isScrubbing = true;
                progressContainer.classList.add('is-scrubbing');
                seek(e);
            });

            window.addEventListener('mousemove', (e) => {
                if (this.isScrubbing) {
                    seek(e);
                }
            });

            window.addEventListener('mouseup', () => {
                if (this.isScrubbing) {
                    this.isScrubbing = false;
                    progressContainer.classList.remove('is-scrubbing');
                }
            });

            progressContainer.addEventListener('touchstart', (e) => {
                this.isScrubbing = true;
                progressContainer.classList.add('is-scrubbing');
                seek(e);
            }, { passive: true });

            window.addEventListener('touchmove', (e) => {
                if (this.isScrubbing) {
                    seek(e);
                }
            }, { passive: true });

            const stopTouchScrub = () => {
                if (this.isScrubbing) {
                    this.isScrubbing = false;
                    progressContainer.classList.remove('is-scrubbing');
                }
            };
            window.addEventListener('touchend', stopTouchScrub, { passive: true });
            window.addEventListener('touchcancel', stopTouchScrub, { passive: true });
        }

        // Playback Speed Selector
        speedItems.forEach(item => {
            item.addEventListener('click', (e) => {
                const speed = parseFloat(item.getAttribute('data-speed'));
                if (!isNaN(speed)) {
                    video.playbackRate = speed;
                    speedItems.forEach(i => i.classList.remove('active', 'fw-bold'));
                    item.classList.add('active', 'fw-bold');
                    if (speedLabel) speedLabel.textContent = `${speed}x`;
                }
            });
        });

        // Picture-in-Picture
        if (btnPiP) {
            if (!document.pictureInPictureEnabled) {
                btnPiP.classList.add('d-none');
            } else {
                btnPiP.addEventListener('click', async () => {
                    try {
                        if (document.pictureInPictureElement) {
                            await document.exitPictureInPicture();
                        } else {
                            await video.requestPictureInPicture();
                        }
                    } catch (e) {
                        console.warn('PiP error:', e);
                    }
                });
            }
        }

        // Fullscreen
        if (btnFullscreen) {
            btnFullscreen.addEventListener('click', () => this.toggleFullscreen());
        }

        const handleFsChange = () => {
            try {
                const isFs = !!(document.fullscreenElement || document.webkitFullscreenElement || document.mozFullScreenElement);
                const videoView = document.getElementById('contentVideoView');
                if (videoView) {
                    videoView.classList.toggle('is-fullscreen', isFs);
                }
                const iconFs = document.getElementById('iconVideoFullscreen');
                if (iconFs) {
                    iconFs.setAttribute('name', isFs ? 'contract' : 'scan');
                }
                // Re-render subtitles after FS transition (ensures overlay visibility)
                try { this.renderActiveSubtitleCue(); } catch (_) {}
                showControls();
            } catch (e) {
                console.warn('fullscreenchange handler error:', e);
            }
        };

        document.addEventListener('fullscreenchange', handleFsChange);
        document.addEventListener('webkitfullscreenchange', handleFsChange);
        document.addEventListener('mozfullscreenchange', handleFsChange);
        // Some browsers fire fullscreenerror - swallow to avoid uncaught throw
        document.addEventListener('fullscreenerror', (e) => console.warn('fullscreen error:', e));
        document.addEventListener('webkitfullscreenerror', (e) => console.warn('webkit fullscreen error:', e));

        video.addEventListener('loadedmetadata', () => {
            this.setupAudioTracks();
            this.setupEmbeddedTextTracks();
        });
    },

    toggleFullscreen() {
        const view = document.getElementById('contentVideoView');
        if (!view) return;
        try {
            const isFs = !!(document.fullscreenElement || document.webkitFullscreenElement || document.mozFullScreenElement);
            if (!isFs) {
                const req = view.requestFullscreen || view.webkitRequestFullscreen || view.webkitEnterFullscreen || view.mozRequestFullScreen;
                if (req) {
                    const p = req.call(view);
                    if (p && p.catch) p.catch(e => console.warn('requestFullscreen failed:', e));
                }
            } else {
                const exit = document.exitFullscreen || document.webkitExitFullscreen || document.webkitCancelFullScreen || document.mozCancelFullScreen;
                if (exit) {
                    const p = exit.call(document);
                    if (p && p.catch) p.catch(e => console.warn('exitFullscreen failed:', e));
                }
            }
        } catch (e) {
            console.warn('toggleFullscreen error:', e);
        }
    },

    flashIndicator(iconName) {
        const ind = document.getElementById('videoCenterIndicator');
        const icon = document.getElementById('videoCenterIndicatorIcon');
        if (!ind || !icon) return;

        icon.setAttribute('name', iconName);
        ind.classList.remove('d-none', 'fading-out');

        clearTimeout(this.indicatorTimeout);
        this.indicatorTimeout = setTimeout(() => {
            ind.classList.add('fading-out');
            setTimeout(() => {
                ind.classList.add('d-none');
                ind.classList.remove('fading-out');
            }, 400);
        }, 150);
    },

    clearSubtitles() { SubtitlesManager.clearSubtitles(); },
    renderActiveSubtitleCue() { SubtitlesManager.renderActiveSubtitleCue(); },
    updateSubsUI() { SubtitlesManager.updateSubsUI(); },
    loadSubtitlesForVideo(path, name) { return SubtitlesManager.loadSubtitlesForVideo(path, name); },
    selectSubtitleTrack(trackId) { return SubtitlesManager.selectSubtitleTrack(trackId); },
    setupSubtitleFileInput() { SubtitlesManager.setupSubtitleFileInput(); },
    cycleSubtitles() { SubtitlesManager.cycleSubtitles(); },
    setupEmbeddedTextTracks() { SubtitlesManager.setupEmbeddedTextTracks(); },
    setupAudioTracks() { SubtitlesManager.setupAudioTracks(); },
    extractVideoMetadataTitle(path, fallbackName) { return Metadata.extractVideoMetadataTitle(path, fallbackName); },
    play(path, name) {
        if (!this.currentPath) {
            this.previousFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
        }
        this.currentPath = path;
        this.currentName = name;
        try { localStorage.setItem('pouchstream:lastOpenedFile', JSON.stringify({ path, name, type: 'video' })); } catch {}

        // Merge the phone's watch progress before loading, so loadedmetadata
        // restores the freshest position instead of racing the async pull.
        const loadVideo = () => {
            if (this.currentPath !== path) return; // user already switched videos
            if (videoEl) {
                videoEl.src = `/api/stream?path=${encodeURIComponent(path)}`;
                videoEl.load();
                const shouldAutoplay = localStorage.getItem('player.video:autoplay') !== 'false';
                if (shouldAutoplay) {
                    videoEl.play().catch(() => {});
                }
            }
        };
        PlayerSync.pullWatchState().finally(() => {
            const conflict = PlayerSync.getConflict(path);
            if (conflict) {
                this.showSyncConflict(path, conflict, loadVideo);
            } else {
                loadVideo();
            }
        });

        const titleEl = document.getElementById('videoTitle');
        const videoEl = document.getElementById('videoPlayer');
        const dlBtn = document.getElementById('btnVideoDownload');
        const btnClose = document.getElementById('btnCloseVideo');
        const videoView = document.getElementById('contentVideoView');
        const workspaceView = document.getElementById('workspaceView');
        const toolbar = document.getElementById('portalToolbar');
        const bufferSpinner = document.getElementById('videoBufferSpinner');
        const controlsBar = document.getElementById('videoControlsBar');
        const topBar = document.getElementById('videoTopBar');
        const playedBar = document.getElementById('videoProgressPlayed');
        const bufferedBar = document.getElementById('videoProgressBuffered');
        const thumb = document.getElementById('videoProgressThumb');
        const currentTimeLabel = document.getElementById('videoCurrentTime');
        const durationLabel = document.getElementById('videoDuration');
        const progressContainer = document.getElementById('videoProgressContainer');

        // Reset progress UI immediately when switching videos
        if (playedBar) playedBar.style.width = '0%';
        if (bufferedBar) bufferedBar.style.width = '0%';
        if (thumb) thumb.style.left = '0%';
        if (currentTimeLabel) currentTimeLabel.textContent = '0:00';
        if (durationLabel) durationLabel.textContent = '0:00';
        if (progressContainer) progressContainer.setAttribute('aria-valuenow', '0');

        // Show file name immediately, then upgrade to metadata title when one exists
        this.currentDisplayTitle = null;
        if (titleEl) titleEl.textContent = name;
        if (dlBtn) dlBtn.href = `/api/stream?path=${encodeURIComponent(path)}&download=true`;

        if (bufferSpinner) bufferSpinner.classList.remove('d-none');
        if (controlsBar) controlsBar.classList.remove('controls-hidden');
        if (topBar) topBar.classList.remove('controls-hidden');
        clearTimeout(this.controlsTimeout);

        this.extractVideoMetadataTitle(path, name).then(metaTitle => {
            // Ignore stale result if the user already switched to another video
            if (this.currentPath !== path) return;
            if (metaTitle && metaTitle !== name) {
                this.currentDisplayTitle = metaTitle;
                if (titleEl) titleEl.textContent = metaTitle;
            }
        }).catch(() => {});

        this.loadSubtitlesForVideo(path, name).catch(err => console.warn('Could not auto-load subtitles:', err));
        this.setupAudioTracks();

        const audioEl = document.getElementById('audioPlayerElement');
        if (audioEl && !audioEl.paused) {
            audioEl.pause();
        }

        const pdfView = document.getElementById('contentPdfView');
        if (pdfView) {
            pdfView.classList.add('d-none');
            pdfView.classList.remove('d-flex');
        }

        const imageView = document.getElementById('contentImageView');
        if (imageView) {
            imageView.classList.add('d-none');
            imageView.classList.remove('d-flex');
        }
        if (workspaceView) workspaceView.classList.add('d-none');
        if (toolbar) toolbar.classList.add('d-none');
        if (videoView) {
            videoView.classList.remove('d-none');
            videoView.classList.add('d-flex');
        }
        if (btnClose) btnClose.focus({ preventScroll: true });
    },

    stop() {
        // Exit native fullscreen if active
        try {
            if (document.fullscreenElement || document.webkitFullscreenElement) {
                const exit = document.exitFullscreen || document.webkitExitFullscreen || document.mozCancelFullScreen;
                if (exit) {
                    const p = exit.call(document);
                    if (p && p.catch) p.catch(() => {});
                }
            }
        } catch (_) {}

        // Force-push the final watch position before dropping references
        try {
            const videoEl = document.getElementById('videoPlayer');
            if (this.currentPath && videoEl && !isNaN(videoEl.currentTime)) {
                PlayerSync.pushWatchState(this.currentPath, videoEl.currentTime, videoEl.duration, true);
            }
        } catch (_) {}
        try {
            const raw = localStorage.getItem('pouchstream:lastOpenedFile');
            if (raw) {
                const obj = JSON.parse(raw);
                if (obj && obj.path === this.currentPath && obj.type === 'video') localStorage.removeItem('pouchstream:lastOpenedFile');
            }
        } catch {}
        this.currentPath = null;
        this.currentName = null;
        this.currentDisplayTitle = null;
        document.getElementById('videoOptionsSheet')?.close?.();
        this.clearSubtitles();

        const videoEl = document.getElementById('videoPlayer');
        const videoView = document.getElementById('contentVideoView');
        const workspaceView = document.getElementById('workspaceView');
        const toolbar = document.getElementById('portalToolbar');
        const bufferSpinner = document.getElementById('videoBufferSpinner');
        const controlsBar = document.getElementById('videoControlsBar');
        const topBar = document.getElementById('videoTopBar');

        clearTimeout(this.controlsTimeout);
        if (controlsBar) controlsBar.classList.remove('controls-hidden');
        if (topBar) topBar.classList.remove('controls-hidden');
        if (bufferSpinner) bufferSpinner.classList.add('d-none');

        if (videoEl) {
            videoEl.pause();
            videoEl.removeAttribute('src');
            videoEl.load();
        }

        if (videoView) {
            videoView.classList.add('d-none');
            videoView.classList.remove('d-flex');
        }
        if (workspaceView) workspaceView.classList.remove('d-none');
        if (toolbar) toolbar.classList.remove('d-none');

        if (this.previousFocus && document.contains(this.previousFocus)) {
            try { this.previousFocus.focus({ preventScroll: true }); } catch (_) {}
        }
        this.previousFocus = null;
    }
};

SubtitlesManager.setPlayer(Player);


