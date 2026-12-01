/**
 * Subtitles and Audio Tracks Manager for Video Player
 */
import { Api } from '../api.js?v=3';
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';

export const SubtitlesManager = {
    player: null,
    setPlayer(p) { this.player = p; },

    srtToWebVtt(srtText) {
        if (!srtText) return 'WEBVTT\n\n';
        // Normalize line endings and strip BOM
        let text = srtText.replace(/^\uFEFF/, '').replace(/\r\n/g, '\n').replace(/\r/g, '\n').trim();

        if (text.startsWith('WEBVTT')) {
            return text;
        }

        // Convert SRT commas in timestamps to periods (00:00:01,234 --> 00:00:03,567)
        text = text.replace(/(\d{2}:\d{2}:\d{2}),(\d{3})/g, '$1.$2');
        text = text.replace(/(\d{2}:\d{2}),(\d{3})/g, '00:$1.$2');

        return 'WEBVTT\n\n' + text;
    },

    clearSubtitles() {
        if (!this.player) return;
        if (this.player.activeBlobUrls) {
            this.player.activeBlobUrls.forEach(url => {
                try { URL.revokeObjectURL(url); } catch (_) {}
            });
            this.player.activeBlobUrls = [];
        }
        this.player.availableSubtitles = [];
        this.player.customTracks = [];
        this.player.currentSubTrackId = 'off';

        if (this.player.videoEl) {
            const tracks = Array.from(this.player.videoEl.querySelectorAll('track'));
            tracks.forEach(t => t.remove());
            if (this.player.videoEl.textTracks) {
                for (let i = 0; i < this.player.videoEl.textTracks.length; i++) {
                    this.player.videoEl.textTracks[i].mode = 'disabled';
                }
            }
        }

        this.renderActiveSubtitleCue();
        this.updateSubsUI();
    },

    renderActiveSubtitleCue() {
        const subOverlay = document.getElementById('videoSubtitleOverlay');
        const subTextEl = document.getElementById('videoSubtitleText');
        if (!subOverlay || !subTextEl) return;

        if (!this.player || this.player.currentSubTrackId === 'off' || !this.player.videoEl) {
            subOverlay.classList.add('d-none');
            subTextEl.textContent = '';
            return;
        }

        let activeText = '';
        if (this.player.videoEl.textTracks) {
            for (let i = 0; i < this.player.videoEl.textTracks.length; i++) {
                const track = this.player.videoEl.textTracks[i];
                if (track.mode === 'showing' || track.mode === 'hidden') {
                    const cues = track.activeCues;
                    if (cues && cues.length > 0) {
                        activeText = Array.from(cues).map(c => c.text).join('\n');
                        break;
                    }
                }
            }
        }

        if (activeText.trim()) {
            subTextEl.textContent = activeText.trim();
            subOverlay.classList.remove('d-none');
        } else {
            subOverlay.classList.add('d-none');
            subTextEl.textContent = '';
        }
    },

    updateSubsUI() {
        const subsList = document.getElementById('videoSubsList');
        const subsLabel = document.getElementById('videoSubsLabel');
        const iconSubs = document.getElementById('iconVideoSubs');

        const isActive = this.player.currentSubTrackId !== 'off';
        if (subsLabel) {
            subsLabel.textContent = isActive ? 'CC (ON)' : 'CC';
        }
        if (iconSubs) {
            iconSubs.style.color = isActive ? '#10b981' : '';
        }

        if (!subsList) return;
        subsList.innerHTML = '';

        // "Off" option
        const offBtn = document.createElement('button');
        offBtn.className = `portal-context-menu-item ${!isActive ? 'active fw-bold' : ''}`;
        offBtn.type = 'button';
        offBtn.setAttribute('data-sub-id', 'off');
        offBtn.innerHTML = `<ion-icon name="close-circle-outline"></ion-icon> <span>Off</span>`;
        offBtn.addEventListener('click', () => this.selectSubtitleTrack('off'));
        subsList.appendChild(offBtn);

        // Render detected folder subtitles and custom subtitles
        this.player.availableSubtitles.forEach(sub => {
            const btn = document.createElement('button');
            const isSubActive = this.player.currentSubTrackId === sub.id;
            btn.className = `portal-context-menu-item ${isSubActive ? 'active fw-bold' : ''}`;
            btn.type = 'button';
            btn.setAttribute('data-sub-id', sub.id);
            const badge = sub.isAutoMatch ? '<span class="badge bg-primary ms-auto" style="font-size: 0.65rem;">Auto</span>' : '';
            btn.innerHTML = `<ion-icon name="document-text-outline"></ion-icon> <span class="text-truncate me-2">${this.escapeHtml(sub.label)}</span>${badge}`;
            btn.addEventListener('click', () => this.selectSubtitleTrack(sub.id));
            subsList.appendChild(btn);
        });

        // Render embedded tracks
        if (this.player.videoEl && this.player.videoEl.textTracks) {
            for (let i = 0; i < this.player.videoEl.textTracks.length; i++) {
                const track = this.player.videoEl.textTracks[i];
                if (track.kind === 'subtitles' || track.kind === 'captions') {
                    const trackId = `embedded:${i}`;
                    const isTrackActive = this.player.currentSubTrackId === trackId;
                    const btn = document.createElement('button');
                    btn.className = `portal-context-menu-item ${isTrackActive ? 'active fw-bold' : ''}`;
                    btn.type = 'button';
                    btn.setAttribute('data-sub-id', trackId);
                    const label = track.label || track.language || `Track ${i + 1}`;
                    btn.innerHTML = `<ion-icon name="subtitles-outline"></ion-icon> <span class="text-truncate">${this.escapeHtml(label)} (Embedded)</span>`;
                    btn.addEventListener('click', () => this.selectSubtitleTrack(trackId));
                    subsList.appendChild(btn);
                }
            }
        }
    },

    escapeHtml(str) {
        if (!str) return '';
        return String(str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#039;');
    },

    async extractVideoMetadataTitle(path, fallbackName) {
        return Metadata.extractVideoMetadataTitle(path, fallbackName);
    },

    async loadSubtitlesForVideo(videoPath, videoName) {
        this.clearSubtitles();

        if (!videoName) return;

        // Base name without extension, e.g. "MyMovie" from "MyMovie.mp4"
        const baseName = videoName.replace(/\.[^/.]+$/, '').toLowerCase();
        const subExtensions = ['srt', 'vtt', 'sub', 'ass', 'txt'];

        // Find matching subtitle files in current directory
        const folderFiles = State.items || [];
        let bestMatch = null;

        folderFiles.forEach(item => {
            if (item.isDirectory) return;
            const ext = (item.extension || '').toLowerCase();
            if (!subExtensions.includes(ext)) return;

            const itemNameLower = item.name.toLowerCase();
            const isExactMatch = itemNameLower === `${baseName}.${ext}` || itemNameLower.startsWith(`${baseName}.`);
            const isSimilar = itemNameLower.includes(baseName) || baseName.includes(item.name.replace(/\.[^/.]+$/, '').toLowerCase());

            const subItem = {
                id: `file:${item.path}`,
                label: item.name,
                path: item.path,
                ext: ext,
                isAutoMatch: isExactMatch || isSimilar
            };

            this.player.availableSubtitles.push(subItem);

            if (isExactMatch && !bestMatch) {
                bestMatch = subItem;
            } else if (isSimilar && !bestMatch) {
                bestMatch = subItem;
            }
        });

        this.updateSubsUI();

        // Respect last user choice stored in localStorage (per-video)
        const saved = this.player.getSavedSubtitle(videoPath);
        if (saved) {
            const isOff = saved === 'off';
            const existsInFiles = this.player.availableSubtitles.some(s => s.id === saved);
            const existsEmbedded = saved.startsWith('embedded:'); // defer until metadata loads
            const existsCustom = saved.startsWith('custom:') && this.player.availableSubtitles.some(s => s.id === saved);
            if (isOff) {
                await this.selectSubtitleTrack('off');
                return;
            }
            if (existsInFiles || existsCustom) {
                await this.selectSubtitleTrack(saved);
                return;
            }
            if (existsEmbedded) {
                // embedded tracks not yet known — store and apply later in setupEmbeddedTextTracks
                this.player.currentSubTrackId = saved;
                this.updateSubsUI();
                return;
            }
        }

        // If an exact or matching subtitle file was detected, auto-load and enable it!
        if (bestMatch) {
            await this.selectSubtitleTrack(bestMatch.id);
        }
    },

    async selectSubtitleTrack(trackId) {
        this.player.currentSubTrackId = trackId;
        // persist choice
        try { this.player.saveSubtitleSelection(this.player.currentPath, trackId); } catch {}

        // Disable all existing HTML track elements and textTracks
        if (this.player.videoEl) {
            const trackEls = this.player.videoEl.querySelectorAll('track');
            trackEls.forEach(t => t.remove());
            if (this.player.videoEl.textTracks) {
                for (let i = 0; i < this.player.videoEl.textTracks.length; i++) {
                    this.player.videoEl.textTracks[i].mode = 'disabled';
                }
            }
        }

        if (trackId === 'off') {
            this.renderActiveSubtitleCue();
            this.updateSubsUI();
            return;
        }

        if (trackId.startsWith('file:')) {
            const filePath = trackId.replace('file:', '');
            try {
                let text = null;
                // Try /api/read first (JSON), fall back to /api/stream raw — both attempts are individually caught to avoid Failed to fetch unhandled
                try {
                    const data = await Api.readFile(filePath);
                    text = (data && typeof data.content === 'string') ? data.content : null;
                } catch (readErr) {
                    console.warn('Subtitle Api.readFile failed, trying stream:', readErr.message);
                }
                if (text == null) {
                    try {
                        const response = await fetch(`/api/stream?path=${encodeURIComponent(filePath)}`);
                        if (!response.ok) throw new Error(`HTTP ${response.status}`);
                        text = await response.text();
                    } catch (streamErr) {
                        console.warn('Subtitle stream fetch failed (tried combinations):', streamErr.message);
                        throw streamErr;
                    }
                }

                if (text) {
                    const vttContent = this.srtToWebVtt(text);
                    const blob = new Blob([vttContent], { type: 'text/vtt' });
                    const blobUrl = URL.createObjectURL(blob);
                    this.player.activeBlobUrls.push(blobUrl);

                    const track = document.createElement('track');
                    track.kind = 'subtitles';
                    track.label = filePath.split('/').pop();
                    track.srclang = 'en';
                    track.src = blobUrl;
                    track.default = true;

                    if (this.player.videoEl) {
                        this.player.videoEl.appendChild(track);
                        const handleTrackReady = () => {
                            if (track.track) {
                                track.track.mode = 'hidden';
                                track.track.oncuechange = () => this.renderActiveSubtitleCue();
                                this.renderActiveSubtitleCue();
                            }
                        };
                        track.addEventListener('load', handleTrackReady);
                        handleTrackReady();
                    }
                }
            } catch (err) {
                console.warn('Failed to load subtitle file:', err);
                this.player.currentSubTrackId = 'off';
                UI.showToast('Subtitles Error', 'Failed to load subtitle file', 'danger');
            }
        } else if (trackId.startsWith('embedded:')) {
            const idx = parseInt(trackId.replace('embedded:', ''), 10);
            if (this.player.videoEl && this.player.videoEl.textTracks && this.player.videoEl.textTracks[idx]) {
                const t = this.player.videoEl.textTracks[idx];
                t.mode = 'hidden';
                t.oncuechange = () => this.renderActiveSubtitleCue();
                this.renderActiveSubtitleCue();
            }
        } else if (trackId.startsWith('custom:')) {
            const customSub = this.player.availableSubtitles.find(s => s.id === trackId);
            if (customSub && customSub.blobUrl) {
                const track = document.createElement('track');
                track.kind = 'subtitles';
                track.label = customSub.label;
                track.srclang = 'en';
                track.src = customSub.blobUrl;
                track.default = true;
                if (this.player.videoEl) {
                    this.player.videoEl.appendChild(track);
                    const handleTrackReady = () => {
                        if (track.track) {
                            track.track.mode = 'hidden';
                            track.track.oncuechange = () => this.renderActiveSubtitleCue();
                            this.renderActiveSubtitleCue();
                        }
                    };
                    track.addEventListener('load', handleTrackReady);
                    handleTrackReady();
                }
            }
        }

        this.renderActiveSubtitleCue();
        this.updateSubsUI();
    },

    setupSubtitleFileInput() {
        const fileInput = document.getElementById('videoSubFileInput');
        if (!fileInput) return;

        fileInput.addEventListener('change', (e) => {
            const file = e.target.files && e.target.files[0];
            if (!file) return;

            const reader = new FileReader();
            reader.onload = (event) => {
                const rawContent = event.target.result;
                const vttContent = this.srtToWebVtt(rawContent);
                const blob = new Blob([vttContent], { type: 'text/vtt' });
                const blobUrl = URL.createObjectURL(blob);
                this.player.activeBlobUrls.push(blobUrl);

                const customId = `custom:${Date.now()}`;
                const subItem = {
                    id: customId,
                    label: file.name,
                    blobUrl: blobUrl,
                    isAutoMatch: false
                };

                this.player.availableSubtitles.push(subItem);
                this.selectSubtitleTrack(customId);
                UI.showToast('Subtitles Loaded', `Loaded "${file.name}"`, 'success');
            };
            reader.onerror = () => {
                UI.showToast('Subtitles Error', `Failed to read "${file.name}"`, 'danger');
            };
            reader.readAsText(file);
            fileInput.value = '';
        });
    },

    cycleSubtitles() {
        const allIds = ['off', ...this.player.availableSubtitles.map(s => s.id)];
        if (this.player.videoEl && this.player.videoEl.textTracks) {
            for (let i = 0; i < this.player.videoEl.textTracks.length; i++) {
                const t = this.player.videoEl.textTracks[i];
                if (t.kind === 'subtitles' || t.kind === 'captions') {
                    allIds.push(`embedded:${i}`);
                }
            }
        }

        const currentIndex = allIds.indexOf(this.player.currentSubTrackId);
        const nextIndex = (currentIndex + 1) % allIds.length;
        this.selectSubtitleTrack(allIds[nextIndex]);
    },

    setupEmbeddedTextTracks() {
        this.updateSubsUI();
        // Re-apply saved embedded choice after tracks become available
        try {
            const saved = this.player.getSavedSubtitle(this.player.currentPath);
            if (saved && saved.startsWith('embedded:')) {
                const idx = parseInt(saved.replace('embedded:', ''), 10);
                const tt = this.player.videoEl && this.player.videoEl.textTracks ? this.player.videoEl.textTracks[idx] : null;
                if (tt && (tt.kind === 'subtitles' || tt.kind === 'captions')) {
                    if (this.player.currentSubTrackId !== saved) {
                        this.selectSubtitleTrack(saved);
                    } else {
                        tt.mode = 'hidden';
                        tt.oncuechange = () => this.renderActiveSubtitleCue();
                        this.renderActiveSubtitleCue();
                        this.updateSubsUI();
                    }
                }
            }
        } catch {}
    },

    setupAudioTracks() {
        const audioList = document.getElementById('videoAudioList');
        const audioLabel = document.getElementById('videoAudioLabel');
        if (!audioList) return;

        audioList.innerHTML = '';
        const video = this.player.videoEl;
        const getTracks = () => {
            if (!video) return [];
            if (video.audioTracks && video.audioTracks.length) return Array.from(video.audioTracks);
            if (video.webkitAudioTracks && video.webkitAudioTracks.length) return Array.from(video.webkitAudioTracks);
            if (video.mozAudioTracks && video.mozAudioTracks.length) return Array.from(video.mozAudioTracks);
            return [];
        };
        const tracks = getTracks();

        // Attach listeners once for late-populating tracks
        if (video && !video._audioTracksBound) {
            video._audioTracksBound = true;
            const recheck = () => { try { this.setupAudioTracks(); } catch {} };
            if (video.audioTracks) {
                video.audioTracks.addEventListener && video.audioTracks.addEventListener('addtrack', recheck);
                video.audioTracks.addEventListener && video.audioTracks.addEventListener('removetrack', recheck);
                video.audioTracks.addEventListener && video.audioTracks.addEventListener('change', recheck);
            }
            // some browsers fire after a short delay
            video.addEventListener('loadeddata', recheck);
        }

        if (tracks.length === 0) {
            const btn = document.createElement('button');
            btn.className = 'portal-context-menu-item active fw-bold';
            btn.type = 'button';
            btn.disabled = true;
            btn.setAttribute('aria-disabled', 'true');
            btn.setAttribute('data-audio-id', 'default');
            btn.innerHTML = `<ion-icon name="volume-high"></ion-icon> <span>Default Audio</span>`;
            audioList.appendChild(btn);
            if (audioLabel) audioLabel.textContent = 'Default Audio';
            // retry once shortly after metadata (tracks often populate late)
            if (!this.player._audioRetry) {
                this.player._audioRetry = setTimeout(() => { this.player._audioRetry = null; this.setupAudioTracks(); }, 600);
            }
            return;
        }
        // Restore saved choice
        const saved = this.player.getSavedAudio(this.player.currentPath);
        if (saved && saved.startsWith('audio:')) {
            const sIdx = parseInt(saved.replace('audio:', ''), 10);
            if (sIdx >= 0 && sIdx < tracks.length) {
                const currentlyEnabled = tracks.findIndex(t => t.enabled);
                if (currentlyEnabled !== sIdx) {
                    tracks.forEach((t, idx) => { t.enabled = idx === sIdx; });
                }
            }
        }
        let activeIdx = tracks.findIndex(t => t.enabled);
        if (activeIdx === -1 && tracks.length > 0) {
            // no track flagged enabled — enable first
            activeIdx = 0;
            tracks[0].enabled = true;
        }
        this.player.currentAudioTrackId = activeIdx >= 0 ? `audio:${activeIdx}` : 'default';
        const activeLabel = activeIdx >= 0 ? (tracks[activeIdx].label || tracks[activeIdx].language || `Audio ${activeIdx + 1}`) : 'Audio';
        if (audioLabel) audioLabel.textContent = tracks.length === 1 ? (tracks[0].label || tracks[0].language || 'Default Audio') : activeLabel;

        tracks.forEach((track, i) => {
            const trackId = `audio:${i}`;
            const isActive = i === activeIdx;
            const btn = document.createElement('button');
            btn.className = `portal-context-menu-item ${isActive ? 'active fw-bold' : ''}`;
            btn.type = 'button';
            btn.setAttribute('data-audio-id', trackId);
            const label = track.label || track.language || `Audio Track ${i + 1}`;
            const langBadge = track.language ? ` <span class="badge bg-secondary ms-1" style="font-size:0.65rem;">${this.escapeHtml(track.language)}</span>` : '';
            btn.innerHTML = `<ion-icon name="${isActive ? 'volume-high' : 'volume-medium'}"></ion-icon> <span>${this.escapeHtml(label)}</span>${langBadge}`;
            btn.addEventListener('click', () => {
                tracks.forEach((t, j) => { t.enabled = j === i; });
                this.player.currentAudioTrackId = trackId;
                try { this.player.saveAudioSelection(this.player.currentPath, trackId); } catch {}
                if (audioLabel) audioLabel.textContent = label;
                this.setupAudioTracks();
                // also persist and flash
                try { this.player.flashIndicator('volume-high'); } catch {}
            });
            audioList.appendChild(btn);
        });
        // persist current if not yet saved
        try { this.player.saveAudioSelection(this.player.currentPath, this.player.currentAudioTrackId); } catch {}
    },

};
