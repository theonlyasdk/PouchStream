/**
 * Audio Visualizer Engine & Canvas Renderer
 */
export const AudioVisualizer = {
    player: null,
    previousFocus: null,
    setPlayer(p) { this.player = p; },
    initVisualizerControls() {
        const btnCloseVis = document.getElementById('btnCloseAudioVisualizer');
        if (btnCloseVis) btnCloseVis.addEventListener('click', () => this.player.closeVisualizer());
        
        // Close visualizer on Esc
        window.addEventListener('keydown', (e) => {
            if (this.player.isVisualizerOpen && e.key === 'Escape') {
                e.preventDefault();
                this.player.closeVisualizer();
            }
        });
        
        // Responsive canvas resize
        window.addEventListener('resize', () => {
            if (this.player.isVisualizerOpen) {
                this.player.resizeVisualizerCanvas();
            }
        });

        // Load saved visualizer preferences
        try {
            const savedCount = parseInt(localStorage.getItem('player.audio.vis:barCount'), 10);
            if (!isNaN(savedCount) && [45, 64, 90, 128, 180].includes(savedCount)) {
                this.player.visBarCount = savedCount;
            }
            const savedConjoined = localStorage.getItem('player.audio.vis:conjoined');
            if (savedConjoined !== null) {
                this.player.visConjoined = savedConjoined === 'true';
            }
            const savedType = localStorage.getItem('player.audio.vis:barType');
            if (savedType && ['mirrored', 'bottom', 'top_down', 'line'].includes(savedType)) {
                this.player.visBarType = savedType;
            }
            const savedColor = localStorage.getItem('player.audio.vis:color');
            if (savedColor && ['white', 'purple', 'blue', 'rainbow', 'gradient_fire', 'green'].includes(savedColor)) {
                this.player.visColor = savedColor;
            }
            const savedSpeed = localStorage.getItem('player.audio.vis:speed');
            if (savedSpeed && ['smooth', 'normal', 'fast', 'ultra'].includes(savedSpeed)) {
                this.player.visSpeed = savedSpeed;
            }
        } catch (_) {}

        // 1. Bar Count / Width Controls
        const selectBarCount = document.getElementById('selectVisBarCount');
        const lblBarWidth = document.getElementById('lblVisBarWidth');
        const barCounts = [45, 64, 90, 128, 180];
        const barLabels = { 45: 'Wide (45)', 64: 'Medium (64)', 90: 'Normal (90)', 128: 'Dense (128)', 180: 'Ultra Dense (180)' };

        const updateBarCountUI = (count) => {
            this.player.visBarCount = count;
            if (selectBarCount) selectBarCount.value = count.toString();
            if (lblBarWidth) lblBarWidth.textContent = barLabels[count] || `${count} bars`;
            try { localStorage.setItem('player.audio.vis:barCount', count.toString()); } catch (_) {}
        };

        if (selectBarCount) {
            selectBarCount.value = this.player.visBarCount.toString();
            if (lblBarWidth) lblBarWidth.textContent = barLabels[this.player.visBarCount] || `${this.player.visBarCount} bars`;
            selectBarCount.addEventListener('change', (e) => {
                updateBarCountUI(parseInt(e.target.value, 10));
            });
        }

        const btnDecWidth = document.getElementById('btnVisWidthDec');
        if (btnDecWidth) {
            btnDecWidth.addEventListener('click', (e) => {
                e.preventDefault();
                e.stopPropagation();
                const idx = barCounts.indexOf(this.player.visBarCount);
                if (idx > 0) updateBarCountUI(barCounts[idx - 1]);
            });
        }

        const btnIncWidth = document.getElementById('btnVisWidthInc');
        if (btnIncWidth) {
            btnIncWidth.addEventListener('click', (e) => {
                e.preventDefault();
                e.stopPropagation();
                const idx = barCounts.indexOf(this.player.visBarCount);
                if (idx !== -1 && idx < barCounts.length - 1) updateBarCountUI(barCounts[idx + 1]);
            });
        }

        // 2. Conjoined Bars Switch
        const switchConjoined = document.getElementById('switchVisConjoined');
        if (switchConjoined) {
            switchConjoined.checked = this.player.visConjoined;
            switchConjoined.addEventListener('change', (e) => {
                this.player.visConjoined = e.target.checked;
                try { localStorage.setItem('player.audio.vis:conjoined', this.player.visConjoined ? 'true' : 'false'); } catch (_) {}
            });
        }

        // 3. Bar Type (Waveform mode)
        const selectBarType = document.getElementById('selectVisBarType');
        const barTypes = ['mirrored', 'bottom', 'top_down', 'line'];
        const updateBarTypeUI = (type) => {
            if (!barTypes.includes(type)) return;
            this.player.visBarType = type;
            if (selectBarType) selectBarType.value = type;
            try { localStorage.setItem('player.audio.vis:barType', type); } catch (_) {}
        };

        if (selectBarType) {
            selectBarType.value = this.player.visBarType;
            selectBarType.addEventListener('change', (e) => updateBarTypeUI(e.target.value));
        }

        const btnPrevType = document.getElementById('btnPrevVisType');
        if (btnPrevType) {
            btnPrevType.addEventListener('click', (e) => {
                e.preventDefault();
                e.stopPropagation();
                const idx = barTypes.indexOf(this.player.visBarType);
                const nextIdx = (idx - 1 + barTypes.length) % barTypes.length;
                updateBarTypeUI(barTypes[nextIdx]);
            });
        }

        const btnNextType = document.getElementById('btnNextVisType');
        if (btnNextType) {
            btnNextType.addEventListener('click', (e) => {
                e.preventDefault();
                e.stopPropagation();
                const idx = barTypes.indexOf(this.player.visBarType);
                const nextIdx = (idx + 1) % barTypes.length;
                updateBarTypeUI(barTypes[nextIdx]);
            });
        }

        // 4. Color Palette
        const selectColor = document.getElementById('selectVisColor');
        const colorList = ['white', 'purple', 'blue', 'rainbow', 'gradient_fire', 'green'];
        const updateColorUI = (col) => {
            if (!colorList.includes(col)) return;
            this.player.visColor = col;
            if (selectColor) selectColor.value = col;
            try { localStorage.setItem('player.audio.vis:color', col); } catch (_) {}
        };

        if (selectColor) {
            selectColor.value = this.player.visColor;
            selectColor.addEventListener('change', (e) => updateColorUI(e.target.value));
        }

        const btnPrevColor = document.getElementById('btnPrevVisColor');
        if (btnPrevColor) {
            btnPrevColor.addEventListener('click', (e) => {
                e.preventDefault();
                e.stopPropagation();
                const idx = colorList.indexOf(this.player.visColor);
                const nextIdx = (idx - 1 + colorList.length) % colorList.length;
                updateColorUI(colorList[nextIdx]);
            });
        }

        const btnNextColor = document.getElementById('btnNextVisColor');
        if (btnNextColor) {
            btnNextColor.addEventListener('click', (e) => {
                e.preventDefault();
                e.stopPropagation();
                const idx = colorList.indexOf(this.player.visColor);
                const nextIdx = (idx + 1) % colorList.length;
                updateColorUI(colorList[nextIdx]);
            });
        }

        // 5. Speed / Animation Parameters
        const selectSpeed = document.getElementById('selectVisSpeed');
        if (selectSpeed) {
            selectSpeed.value = this.player.visSpeed;
            selectSpeed.addEventListener('change', (e) => {
                this.player.visSpeed = e.target.value;
                if (this.player.analyser) {
                    this.player.applyAnalyserSmoothing();
                }
                try { localStorage.setItem('player.audio.vis:speed', this.player.visSpeed); } catch (_) {}
            });
        }
    },

    applyAnalyserSmoothing() {
        if (!this.player.analyser) return;
        switch (this.player.visSpeed) {
            case 'smooth':
                this.player.analyser.smoothingTimeConstant = 0.88;
                break;
            case 'fast':
                this.player.analyser.smoothingTimeConstant = 0.55;
                break;
            case 'ultra':
                this.player.analyser.smoothingTimeConstant = 0.2;
                break;
            case 'normal':
            default:
                this.player.analyser.smoothingTimeConstant = 0.78;
                break;
        }
    },

    openVisualizer() {
        if (!this.player.currentPath) return;
        const view = document.getElementById('contentAudioVisualizer');
        const workspace = document.getElementById('workspaceView');
        const toolbar = document.getElementById('portalToolbar');
        if (!view) return;

        if (!this.player.isVisualizerOpen) {
            this.previousFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
        }

        if (this.player.closeVisTimeout) {
            clearTimeout(this.player.closeVisTimeout);
            this.player.closeVisTimeout = null;
        }

        // Hide workspace/toolbar so visualizer occupies the main space above the bottom bar
        if (workspace) workspace.classList.add('d-none');
        if (toolbar) toolbar.classList.add('d-none');

        // Show view and trigger slide-in animation
        view.classList.remove('d-none', 'closing');
        view.classList.add('show');
        this.player.isVisualizerOpen = true;

        // Sync visualizer title
        const t2 = document.getElementById('audioVisualizerTitle');
        if (t2) t2.textContent = this.player.currentName || 'Audio Visualizer';
        
        this.player.updatePlayState(!this.player.audio.paused);
        this.player.updateProgress();
        this.player.ensureVisualizerAudioContext();
        this.player.startVisualizer();

        // Ensure canvas fills correctly to container box
        requestAnimationFrame(() => this.player.resizeVisualizerCanvas());
        setTimeout(() => this.player.resizeVisualizerCanvas(), 50);
        setTimeout(() => this.player.resizeVisualizerCanvas(), 320);

        const btnCloseVis = document.getElementById('btnCloseAudioVisualizer');
        if (btnCloseVis) btnCloseVis.focus({ preventScroll: true });
    },

    closeVisualizer(immediate = false) {
        const view = document.getElementById('contentAudioVisualizer');
        const workspace = document.getElementById('workspaceView');
        const toolbar = document.getElementById('portalToolbar');
        if (!view) return;

        const restorePreviousFocus = () => {
            if (this.previousFocus && document.contains(this.previousFocus)) {
                try { this.previousFocus.focus({ preventScroll: true }); } catch (_) {}
            }
            this.previousFocus = null;
        };

        if (this.player && this.player.closeVisTimeout) {
            clearTimeout(this.player.closeVisTimeout);
            this.player.closeVisTimeout = null;
        }

        if (this.player) {
            this.player.isVisualizerOpen = false;
            this.player.stopVisualizer();
        }

        if (immediate) {
            view.classList.remove('show', 'closing');
            view.classList.add('d-none');
            if (workspace) workspace.classList.remove('d-none');
            if (toolbar) toolbar.classList.remove('d-none');
            restorePreviousFocus();
            return;
        }

        // Trigger smooth slide down animation
        view.classList.remove('show');
        view.classList.add('closing');

        const timeout = setTimeout(() => {
            view.classList.remove('closing');
            view.classList.add('d-none');
            if (workspace) workspace.classList.remove('d-none');
            if (toolbar) toolbar.classList.remove('d-none');
            if (this.player) this.player.closeVisTimeout = null;
            restorePreviousFocus();
        }, 200);
        if (this.player) this.player.closeVisTimeout = timeout;
    },

    resizeVisualizerCanvas() {
        if (!this.player.visualizerCanvas) return;
        const canvas = this.player.visualizerCanvas;
        const rect = canvas.getBoundingClientRect();
        if (!rect.width || !rect.height) return;
        const dpr = window.devicePixelRatio || 1;
        const w = Math.floor(rect.width * dpr);
        const h = Math.floor(rect.height * dpr);
        if (canvas.width !== w || canvas.height !== h) {
            canvas.width = w;
            canvas.height = h;
        }
    },

    ensureVisualizerAudioContext() {
        if (!this.player.audio || this.player.audioContext) return;
        try {
            const AudioCtx = window.AudioContext || window.webkitAudioContext;
            if (!AudioCtx) return;
            this.player.audioContext = new AudioCtx();
            this.player.analyser = this.player.audioContext.createAnalyser();
            this.player.analyser.fftSize = 512;
            this.player.applyAnalyserSmoothing();
            this.player.sourceNode = this.player.audioContext.createMediaElementSource(this.player.audio);
            this.player.sourceNode.connect(this.player.analyser);
            this.player.analyser.connect(this.player.audioContext.destination);
        } catch (e) {
            console.warn('Visualizer AudioContext failed:', e);
        }
    },

    getBarColor(ctx, index, total, height, value) {
        switch (this.player.visColor) {
            case 'purple':
                return '#a855f7';
            case 'blue':
                return '#3b82f6';
            case 'green':
                return '#10b981';
            case 'gradient_fire': {
                const grad = ctx.createLinearGradient(0, height, 0, 0);
                grad.addColorStop(0, '#f97316');
                grad.addColorStop(0.6, '#ef4444');
                grad.addColorStop(1, '#fbbf24');
                return grad;
            }
            case 'rainbow': {
                const hue = Math.floor((index / total) * 320);
                return `hsl(${hue}, 85%, 65%)`;
            }
            case 'white':
            default:
                return '#e5e7eb';
        }
    },

    startVisualizer() {
        if (!this.player.visualizerCtx || !this.player.analyser) {
            // Fallback fake waveform if analyser not available
            this.player.drawFakeWaveform();
            return;
        }
        if (this.player.audioContext && this.player.audioContext.state === 'suspended') {
            this.player.audioContext.resume().catch(() => {});
        }
        const canvas = this.player.visualizerCanvas;
        const ctx = this.player.visualizerCtx;
        const analyser = this.player.analyser;
        const bufferLength = analyser.frequencyBinCount;
        const dataArray = new Uint8Array(bufferLength);
        
        const draw = () => {
            if (!this.player.isVisualizerOpen) return;
            this.player.visualizerAnimId = requestAnimationFrame(draw);
            analyser.getByteFrequencyData(dataArray);
            
            const width = canvas.width;
            const height = canvas.height;
            if (!width || !height) return;

            // Flush minimalistic background
            ctx.fillStyle = '#000000';
            ctx.fillRect(0, 0, width, height);

            const barCount = this.player.visBarCount || 90;
            const step = Math.max(1, Math.floor(bufferLength / barCount));
            const barWidth = this.player.visConjoined ? (width / barCount) : ((width / barCount) * 0.72);
            const gap = this.player.visConjoined ? 0 : ((width / barCount) * 0.28);
            const type = this.player.visBarType || 'mirrored';

            if (type === 'line') {
                ctx.beginPath();
                ctx.lineWidth = Math.max(2, Math.floor(width / barCount));
                ctx.strokeStyle = this.player.getBarColor(ctx, 0, barCount, height, 200);
                let x = 0;
                for (let i = 0; i < barCount; i++) {
                    const idx = i * step;
                    let value = dataArray[idx] || 0;
                    if (this.player.audio.paused) {
                        value = value * 0.15 + 8 + Math.sin(Date.now() * 0.001 + i) * 4;
                    }
                    const barHeight = Math.max(4, (value / 255) * height * 0.85);
                    const y = (height - barHeight) / 2;
                    if (i === 0) ctx.moveTo(x, y);
                    else ctx.lineTo(x, y);
                    x += barWidth + gap;
                }
                ctx.stroke();
                return;
            }

            let x = 0;
            for (let i = 0; i < barCount; i++) {
                const idx = i * step;
                let value = dataArray[idx] || 0;
                if (this.player.audio.paused) {
                    value = value * 0.15 + 8 + Math.sin(Date.now() * 0.001 + i) * 4;
                }
                const barHeight = Math.max(4, (value / 255) * height * 0.85);
                ctx.fillStyle = this.player.getBarColor(ctx, i, barCount, height, value);

                if (type === 'bottom') {
                    // Standard bottom-up bars
                    const y = height - barHeight;
                    ctx.fillRect(x, y, barWidth, barHeight);
                } else if (type === 'top_down') {
                    // Top-down bars
                    ctx.fillRect(x, 0, barWidth, barHeight);
                } else {
                    // Mirrored (center out)
                    const y = (height - barHeight) / 2;
                    ctx.fillRect(x, y, barWidth, barHeight);
                }
                x += barWidth + gap;
            }
        };
        draw();
    },

    drawFakeWaveform() {
        if (!this.player.visualizerCtx || !this.player.visualizerCanvas) return;
        const canvas = this.player.visualizerCanvas;
        const ctx = this.player.visualizerCtx;
        
        const draw = () => {
            if (!this.player.isVisualizerOpen) return;
            this.player.visualizerAnimId = requestAnimationFrame(draw);
            
            const width = canvas.width;
            const height = canvas.height;
            if (!width || !height) return;

            ctx.fillStyle = '#000000';
            ctx.fillRect(0, 0, width, height);

            const barCount = this.player.visBarCount || 90;
            const barWidth = this.player.visConjoined ? (width / barCount) : ((width / barCount) * 0.72);
            const gap = this.player.visConjoined ? 0 : ((width / barCount) * 0.28);
            const type = this.player.visBarType || 'mirrored';
            const time = Date.now() * (this.player.visSpeed === 'fast' ? 0.0035 : this.player.visSpeed === 'ultra' ? 0.005 : this.player.visSpeed === 'smooth' ? 0.0012 : 0.002);

            if (type === 'line') {
                ctx.beginPath();
                ctx.lineWidth = Math.max(2, Math.floor(width / barCount));
                ctx.strokeStyle = this.player.getBarColor(ctx, 0, barCount, height, 200);
                let x = 0;
                for (let i = 0; i < barCount; i++) {
                    const base = 20 + Math.sin(i * 0.3 + time) * 15 + Math.sin(i * 0.7 - time * 0.5) * 10;
                    const barHeight = this.player.audio && !this.player.audio.paused ? Math.max(6, base + Math.sin(i * 0.5 + time * 2) * 20) : Math.max(4, 12 + Math.sin(i * 0.4 + time * 0.5) * 6);
                    const y = (height - barHeight) / 2;
                    if (i === 0) ctx.moveTo(x, y);
                    else ctx.lineTo(x, y);
                    x += barWidth + gap;
                }
                ctx.stroke();
                return;
            }

            let x = 0;
            for (let i = 0; i < barCount; i++) {
                const base = 20 + Math.sin(i * 0.3 + time) * 15 + Math.sin(i * 0.7 - time * 0.5) * 10;
                const barHeight = this.player.audio && !this.player.audio.paused ? Math.max(6, base + Math.sin(i * 0.5 + time * 2) * 20) : Math.max(4, 12 + Math.sin(i * 0.4 + time * 0.5) * 6);
                ctx.fillStyle = this.player.getBarColor(ctx, i, barCount, height, barHeight);

                if (type === 'bottom') {
                    const y = height - barHeight;
                    ctx.fillRect(x, y, barWidth, barHeight);
                } else if (type === 'top_down') {
                    ctx.fillRect(x, 0, barWidth, barHeight);
                } else {
                    const y = (height - barHeight) / 2;
                    ctx.fillRect(x, y, barWidth, barHeight);
                }
                x += barWidth + gap;
            }
        };
        draw();
    },

    stopVisualizer() {
        if (this.player.visualizerAnimId) {
            cancelAnimationFrame(this.player.visualizerAnimId);
            this.player.visualizerAnimId = null;
        }
    }
};
