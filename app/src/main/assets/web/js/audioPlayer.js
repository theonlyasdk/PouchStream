import { AudioVisualizer } from './modules/visualizer.js?v=3';
/**
 * PouchStream Dedicated Audio Player Module
 */
import { State } from './state.js?v=3';
import { UI } from './ui.js?v=3';

export const AudioPlayer = {
    audio: null,
    currentPath: null,
    currentName: null,
    loopMode: 'off', // 'off', 'all', 'one'
    playlist: [],
    currentIndex: -1,
    isSeeking: false,
    lastNonZeroVolume: 1,

    // Visualizer state & configurable parameters
    visualizerCanvas: null,
    visualizerCtx: null,
    audioContext: null,
    analyser: null,
    sourceNode: null,
    visualizerAnimId: null,
    isVisualizerOpen: false,
    openVisTimeout: null,
    closeVisTimeout: null,
    visBarCount: 90, // 45, 64, 90, 128, 180
    visConjoined: false,
    visBarType: 'mirrored', // 'mirrored', 'bottom', 'top_down', 'line'
    visColor: 'white', // 'white', 'purple', 'blue', 'rainbow', 'gradient_fire', 'green'
    visSpeed: 'normal', // 'smooth', 'normal', 'fast', 'ultra'

    init() {
        this.audio = document.getElementById('audioPlayerElement');
        if (!this.audio) return;

        this.visualizerCanvas = document.getElementById('audioVisualizerCanvas');
        if (this.visualizerCanvas) {
            this.visualizerCtx = this.visualizerCanvas.getContext('2d');
        }

        const btnPlayPause = document.getElementById('btnAudioPlayPause');
        const btnPrev = document.getElementById('btnAudioPrev');
        const btnNext = document.getElementById('btnAudioNext');
        const btnRewind = document.getElementById('btnAudioRewind');
        const btnForward = document.getElementById('btnAudioForward');
        const btnLoop = document.getElementById('btnAudioLoop');
        const btnMute = document.getElementById('btnAudioMute');
        const btnClose = document.getElementById('btnAudioClose');
        const volumeSlider = document.getElementById('audioVolumeSlider');
        const progressContainer = document.getElementById('audioProgressContainer');
        const iconBox = document.getElementById('audioIconBox');
        const trackInfoClickable = document.getElementById('audioTrackInfoClickable');

        if (btnPlayPause) {
            btnPlayPause.addEventListener('click', (e) => {
                e.currentTarget.blur();
                this.togglePlay();
            });
        }

        // Global keyboard shortcuts for Audio Player (Space / K to play/pause)
        window.addEventListener('keydown', (e) => {
            const isSpace = e.code === 'Space' || e.key === ' ' || e.keyCode === 32;
            const isK = (e.key === 'k' || e.key === 'K') && !e.ctrlKey && !e.metaKey && !e.altKey;
            if (isSpace || isK) {
                const activeEl = document.activeElement;
                if (activeEl && (activeEl.tagName === 'INPUT' || activeEl.tagName === 'TEXTAREA' || activeEl.tagName === 'SELECT' || activeEl.isContentEditable)) {
                    return;
                }
                if (document.querySelector('.modal.show')) {
                    return;
                }
                const blockingViewIds = [
                    'contentVideoView',
                    'contentImageView',
                    'contentPdfView',
                    'contentEditorView',
                    'contentMovieModeView'
                ];
                const isOtherViewerOpen = blockingViewIds.some((id) => {
                    const el = document.getElementById(id);
                    return el && !el.classList.contains('d-none');
                });
                if (isOtherViewerOpen) {
                    return;
                }
                if (this.audio && this.currentPath) {
                    e.preventDefault();
                    e.stopPropagation();
                    if (activeEl && activeEl.tagName === 'BUTTON') {
                        activeEl.blur();
                    }
                    this.togglePlay();
                }
            }
        }, true);
        if (btnPrev) {
            btnPrev.addEventListener('click', () => this.playPrevious());
        }
        if (btnNext) {
            btnNext.addEventListener('click', () => this.playNext());
        }
        if (btnRewind) {
            btnRewind.addEventListener('click', () => this.seekDelta(-10));
        }
        if (btnForward) {
            btnForward.addEventListener('click', () => this.seekDelta(10));
        }
        if (btnLoop) {
            btnLoop.addEventListener('click', () => this.toggleLoop());
        }
        if (btnMute) {
            btnMute.addEventListener('click', () => this.toggleMute());
        }
        if (btnClose) {
            btnClose.addEventListener('click', () => this.stop());
        }
        // Click or keyboard activate on icon / track info toggles visualizer (opens or dismisses)
        const bindVisualizerToggle = (el) => {
            if (!el) return;
            el.setAttribute('role', 'button');
            el.setAttribute('tabindex', '0');
            el.setAttribute('aria-label', 'Toggle audio visualizer');
            el.addEventListener('click', () => this.toggleVisualizer());
            el.addEventListener('keydown', (e) => {
                if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault();
                    this.toggleVisualizer();
                }
            });
        };
        bindVisualizerToggle(iconBox);
        bindVisualizerToggle(trackInfoClickable);
        // Visualizer controls & Options menu
        AudioVisualizer.setPlayer(this);
        this.initVisualizerControls();

        if (volumeSlider) {
            const savedVol = localStorage.getItem('player.audio:volume');
            if (savedVol !== null) {
                const vol = parseFloat(savedVol);
                this.audio.volume = isNaN(vol) ? 1 : Math.max(0, Math.min(1, vol));
                volumeSlider.value = this.audio.volume;
                if (this.audio.volume > 0) this.lastNonZeroVolume = this.audio.volume;
            }
            volumeSlider.addEventListener('input', (e) => {
                const vol = parseFloat(e.target.value);
                this.audio.volume = vol;
                this.audio.muted = false;
                if (vol > 0) this.lastNonZeroVolume = vol;
                localStorage.setItem('player.audio:volume', vol);
                this.updateVolumeIcon();
            });
        }

        if (progressContainer) {
            progressContainer.setAttribute('role', 'slider');
            progressContainer.setAttribute('tabindex', '0');
            progressContainer.setAttribute('aria-label', 'Seek audio');
            progressContainer.setAttribute('aria-valuemin', '0');
            progressContainer.setAttribute('aria-valuemax', '100');
            progressContainer.setAttribute('aria-valuenow', '0');

            progressContainer.addEventListener('keydown', (e) => {
                if (!this.audio || !this.audio.duration) return;
                if (e.key === 'ArrowLeft') {
                    e.preventDefault();
                    this.seekDelta(-5);
                    this.updateProgress();
                } else if (e.key === 'ArrowRight') {
                    e.preventDefault();
                    this.seekDelta(5);
                    this.updateProgress();
                } else if (e.key === 'Home') {
                    e.preventDefault();
                    this.audio.currentTime = 0;
                    this.updateProgress();
                } else if (e.key === 'End') {
                    e.preventDefault();
                    this.audio.currentTime = this.audio.duration;
                    this.updateProgress();
                }
            });

            const getClientX = (e) => {
                if (e.touches && e.touches.length > 0) return e.touches[0].clientX;
                if (e.changedTouches && e.changedTouches.length > 0) return e.changedTouches[0].clientX;
                return e.clientX;
            };

            const handleSeek = (e) => {
                if (!this.audio.duration) return;
                const rect = progressContainer.getBoundingClientRect();
                const clientX = getClientX(e);
                const pos = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
                this.audio.currentTime = pos * this.audio.duration;
                this.updateProgress();
            };

            // Mouse scrub
            progressContainer.addEventListener('mousedown', (e) => {
                this.isSeeking = true;
                handleSeek(e);
                const onMouseMove = (ev) => {
                    if (this.isSeeking) handleSeek(ev);
                };
                const onMouseUp = () => {
                    this.isSeeking = false;
                    window.removeEventListener('mousemove', onMouseMove);
                    window.removeEventListener('mouseup', onMouseUp);
                };
                window.addEventListener('mousemove', onMouseMove);
                window.addEventListener('mouseup', onMouseUp);
            });

            // Touch scrub for mobile
            progressContainer.addEventListener('touchstart', (e) => {
                this.isSeeking = true;
                handleSeek(e);
                const onTouchMove = (ev) => {
                    if (this.isSeeking) handleSeek(ev);
                };
                const onTouchEnd = () => {
                    this.isSeeking = false;
                    window.removeEventListener('touchmove', onTouchMove);
                    window.removeEventListener('touchend', onTouchEnd);
                };
                window.addEventListener('touchmove', onTouchMove, { passive: true });
                window.addEventListener('touchend', onTouchEnd, { passive: true });
            }, { passive: true });
        }

        this.audio.addEventListener('timeupdate', () => {
            if (!this.isSeeking) this.updateProgress();
        });

        this.audio.addEventListener('progress', () => {
            this.updateBuffered();
        });

        this.audio.addEventListener('play', () => {
            this.updatePlayState(true);
        });

        this.audio.addEventListener('pause', () => {
            this.updatePlayState(false);
        });

        this.audio.addEventListener('ended', () => {
            this.handleTrackEnded();
        });

        this.audio.addEventListener('error', (e) => {
            console.error('Audio playback error:', e);
            const code = this.audio.error?.code;
            let msg = 'Failed to play audio stream';
            if (code === 2) msg = 'Network error while loading audio';
            else if (code === 3) msg = 'Audio decoding failed or format unsupported';
            else if (code === 4) msg = 'Audio format or MIME type not supported';
            UI.showToast('Audio Error', msg, 'danger');
            this.updatePlayState(false);
        });
    },

    updatePlaylist() {
        if (!this.playlist || this.playlist.length === 0) {
            const items = State.getFilteredItems();
            this.playlist = items.filter(i => UI.isAudio(i));
        }
        this.currentIndex = this.playlist.findIndex(i => i.path === this.currentPath);
    },

    play(path, name) {
        if (!this.audio) return;

        // If clicking currently active track, toggle play/pause
        if (this.currentPath === path) {
            this.togglePlay();
            return;
        }

        // Pause video player if active
        const videoEl = document.getElementById('videoPlayer');
        if (videoEl && !videoEl.paused) {
            videoEl.pause();
        }

        this.currentPath = path;
        this.currentName = name || path.split('/').pop();

        // Check if the played track belongs to currently filtered items
        const items = State.getFilteredItems();
        const currentFolderAudio = items.filter(i => UI.isAudio(i));
        if (currentFolderAudio.some(i => i.path === path)) {
            this.playlist = currentFolderAudio;
        } else if (!this.playlist.some(i => i.path === path)) {
            this.playlist = [{ path, name: this.currentName, isDirectory: false }];
        }
        this.currentIndex = this.playlist.findIndex(i => i.path === this.currentPath);

        const bar = document.getElementById('bottomAudioPlayer');
        if (bar) {
            bar.classList.remove('d-none');
            bar.classList.add('d-flex');
            void bar.offsetHeight;
            requestAnimationFrame(() => {
                bar.classList.add('show');
            });
        }

        const titleEl = document.getElementById('audioTrackTitle');
        const subEl = document.getElementById('audioTrackSub');
        const dlBtn = document.getElementById('btnAudioDownload');

        if (titleEl) titleEl.textContent = this.currentName;
        if (subEl) subEl.textContent = path.includes('/') ? path.substring(0, path.lastIndexOf('/')) : 'Root Directory';
        if (dlBtn) {
            dlBtn.href = `/api/stream?path=${encodeURIComponent(path)}&download=true`;
            dlBtn.download = this.currentName;
        }
        // Sync visualizer header if open
        const visTitle = document.getElementById('audioVisualizerTitle');
        const visDl = document.getElementById('btnAudioVisualizerDownload');
        if (visTitle) visTitle.textContent = this.currentName;
        if (visDl) {
            visDl.href = `/api/stream?path=${encodeURIComponent(path)}&download=true`;
            visDl.download = this.currentName;
        }

        this.audio.src = `/api/stream?path=${encodeURIComponent(path)}`;
        this.audio.currentTime = 0;
        this.audio.play().catch(e => {
            console.warn('Autoplay prevented or interrupted:', e);
        });

        this.updatePlayState(true);
        this.updateVolumeIcon();
        this.ensureVisualizerAudioContext();
    },

    togglePlay() {
        if (!this.audio || !this.currentPath) return;
        if (this.audio.paused) {
            const videoEl = document.getElementById('videoPlayer');
            if (videoEl && !videoEl.paused) videoEl.pause();
            this.audio.play().catch(console.error);
        } else {
            this.audio.pause();
        }
    },

    stop() {
        if (!this.audio) return;
        this.audio.pause();
        this.audio.currentTime = 0;
        this.audio.removeAttribute('src');
        this.currentPath = null;
        this.currentName = null;

        this.closeVisualizer(true);
        const bar = document.getElementById('bottomAudioPlayer');
        if (bar) {
            bar.classList.remove('show');
            setTimeout(() => {
                bar.classList.add('d-none');
                bar.classList.remove('d-flex');
            }, 380);
        }
        this.stopVisualizer();
    },

    playNext() {
        this.updatePlaylist();
        if (this.playlist.length === 0) return;
        let nextIdx = this.currentIndex + 1;
        if (nextIdx >= this.playlist.length) {
            nextIdx = 0; // wrap around
        }
        const nextItem = this.playlist[nextIdx];
        if (nextItem) {
            this.play(nextItem.path, nextItem.name);
        }
    },

    playPrevious() {
        this.updatePlaylist();
        if (this.playlist.length === 0) return;
        let prevIdx = this.currentIndex - 1;
        if (prevIdx < 0) {
            prevIdx = this.playlist.length - 1; // wrap around
        }
        const prevItem = this.playlist[prevIdx];
        if (prevItem) {
            this.play(prevItem.path, prevItem.name);
        }
    },

    seekDelta(seconds) {
        if (!this.audio || !this.audio.duration) return;
        this.audio.currentTime = Math.max(0, Math.min(this.audio.duration, this.audio.currentTime + seconds));
    },

    toggleLoop() {
        const icon = document.getElementById('iconAudioLoop');
        const btn = document.getElementById('btnAudioLoop');
        if (this.loopMode === 'off') {
            this.loopMode = 'all';
            if (btn) btn.title = 'Repeat: All';
            if (icon) {
                icon.style.color = '#a855f7';
                icon.name = 'repeat';
            }
            UI.showToast('Loop Mode', 'Repeat: All', 'primary');
        } else if (this.loopMode === 'all') {
            this.loopMode = 'one';
            if (btn) btn.title = 'Repeat: Current Track';
            if (icon) {
                icon.style.color = '#10b981';
                icon.name = 'repeat-outline';
            }
            UI.showToast('Loop Mode', 'Repeat: Current Track', 'primary');
        } else {
            this.loopMode = 'off';
            if (btn) btn.title = 'Repeat: Off';
            if (icon) {
                icon.style.color = '';
                icon.name = 'repeat';
            }
            UI.showToast('Loop Mode', 'Repeat: Off', 'secondary');
        }
    },

    handleTrackEnded() {
        if (this.loopMode === 'one') {
            this.audio.currentTime = 0;
            this.audio.play().catch(console.error);
            return;
        }
        this.updatePlaylist();
        if (this.currentIndex < this.playlist.length - 1) {
            this.playNext();
        } else if (this.loopMode === 'all') {
            this.playNext(); // wraps to 0
        } else {
            this.updatePlayState(false);
        }
    },

    toggleMute() {
        if (!this.audio) return;
        if (this.audio.muted) {
            this.audio.muted = false;
            if (this.audio.volume === 0) {
                this.audio.volume = this.lastNonZeroVolume || 0.5;
            }
        } else {
            if (this.audio.volume > 0) this.lastNonZeroVolume = this.audio.volume;
            this.audio.muted = true;
        }
        this.updateVolumeIcon();
    },

    updateVolumeIcon() {
        const icon = document.getElementById('iconAudioVolume');
        const iconPopup = document.getElementById('iconAudioVolumePopup');
        const slider = document.getElementById('audioVolumeSlider');
        const lblPercent = document.getElementById('lblAudioVolumePercent');
        let iconName = 'volume-high';
        if (this.audio.muted || this.audio.volume === 0) {
            iconName = 'volume-mute';
            if (slider) slider.value = 0;
        } else if (this.audio.volume < 0.5) {
            iconName = 'volume-low';
            if (slider) slider.value = this.audio.volume;
        } else {
            iconName = 'volume-high';
            if (slider) slider.value = this.audio.volume;
        }
        if (icon) icon.name = iconName;
        if (iconPopup) iconPopup.name = iconName;
        if (lblPercent) lblPercent.textContent = `${Math.round((this.audio.muted ? 0 : this.audio.volume) * 100)}%`;
    },

    updatePlayState(isPlaying) {
        const icon = document.getElementById('iconAudioPlayPause');
        if (icon) {
            icon.name = isPlaying ? 'pause' : 'play';
        }
        const visIcon = document.getElementById('iconAudioVisualizerPlayPause');
        if (visIcon) visIcon.name = isPlaying ? 'pause' : 'play';
        const visBtnText = document.querySelector('#btnAudioVisualizerPlayPause span');
        if (visBtnText) visBtnText.textContent = isPlaying ? 'Pause' : 'Play';
    },

    updateProgress() {
        if (!this.audio) return;
        const cur = this.audio.currentTime || 0;
        const dur = this.audio.duration || 0;
        const pct = dur > 0 ? (cur / dur) * 100 : 0;

        const playedBar = document.getElementById('audioProgressPlayed');
        const thumb = document.getElementById('audioProgressThumb');
        const curLabel = document.getElementById('audioCurrentTime');
        const durLabel = document.getElementById('audioDuration');
        const visPlayed = document.getElementById('audioVisualizerProgressPlayed');
        const visThumb = document.getElementById('audioVisualizerProgressThumb');
        const visCur = document.getElementById('audioVisualizerCurrentTime');
        const visDur = document.getElementById('audioVisualizerDuration');
        const visTimeDisplay = document.getElementById('audioVisualizerTimeDisplay');

        if (playedBar) playedBar.style.width = `${pct}%`;
        if (thumb) thumb.style.left = `${pct}%`;
        const progressContainer = document.getElementById('audioProgressContainer');
        if (progressContainer) {
            progressContainer.setAttribute('aria-valuenow', String(Math.round(pct)));
            progressContainer.setAttribute('aria-valuetext', `${this.formatTime(cur)} of ${this.formatTime(dur)}`);
        }
        if (curLabel) curLabel.textContent = this.formatTime(cur);
        if (durLabel) durLabel.textContent = this.formatTime(dur);
        if (visPlayed) visPlayed.style.width = `${pct}%`;
        if (visThumb) visThumb.style.left = `${pct}%`;
        if (visCur) visCur.textContent = this.formatTime(cur);
        if (visDur) visDur.textContent = this.formatTime(dur);
        if (visTimeDisplay) visTimeDisplay.textContent = `${this.formatTime(cur)} / ${this.formatTime(dur)}`;
    },

    updateBuffered() {
        if (!this.audio || !this.audio.duration) return;
        const buf = this.audio.buffered;
        if (buf && buf.length > 0) {
            const end = buf.end(buf.length - 1);
            const pct = (end / this.audio.duration) * 100;
            const bufBar = document.getElementById('audioProgressBuffered');
            if (bufBar) bufBar.style.width = `${pct}%`;
            const visBuf = document.getElementById('audioVisualizerProgressBuffered');
            if (visBuf) visBuf.style.width = `${pct}%`;
        }
    },

    formatTime(sec) {
        if (isNaN(sec) || sec < 0) return '0:00';
        const m = Math.floor(sec / 60);
        const s = Math.floor(sec % 60);
        return `${m}:${s < 10 ? '0' : ''}${s}`;
    },

    toggleVisualizer() {
        if (this.isVisualizerOpen) {
            this.closeVisualizer();
        } else {
            this.openVisualizer();
        }
    },

    initVisualizerControls() { AudioVisualizer.initVisualizerControls(); },
    applyAnalyserSmoothing() { AudioVisualizer.applyAnalyserSmoothing(); },
    openVisualizer() { AudioVisualizer.openVisualizer(); },
    closeVisualizer(immediate = false) { AudioVisualizer.closeVisualizer(immediate); },
    resizeVisualizerCanvas() { AudioVisualizer.resizeVisualizerCanvas(); },
    ensureVisualizerAudioContext() { AudioVisualizer.ensureVisualizerAudioContext(); },
    getBarColor(idx, total) { return AudioVisualizer.getBarColor(idx, total); },
    startVisualizer() { AudioVisualizer.startVisualizer(); },
    drawFakeWaveform(ctx, w, h) { AudioVisualizer.drawFakeWaveform(ctx, w, h); },
    stopVisualizer() { AudioVisualizer.stopVisualizer(); }
};

AudioVisualizer.setPlayer(AudioPlayer);

