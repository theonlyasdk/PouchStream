/**
 * PouchStream UI & Presentation Module
 */
import { State } from './state.js?v=3';

export const UI = {
    formatBytes(bytes) {
        if (!bytes || bytes === 0) return '0 B';
        const k = 1024;
        const units = ['B', 'KB', 'MB', 'GB', 'TB'];
        const i = Math.floor(Math.log(bytes) / Math.log(k));
        return parseFloat((bytes / Math.pow(k, i)).toFixed(1)) + ' ' + units[i];
    },

    formatDate(timestamp) {
        if (!timestamp) return '—';
        const d = new Date(timestamp);
        const yyyy = d.getFullYear();
        const mm = String(d.getMonth() + 1).padStart(2, '0');
        const dd = String(d.getDate()).padStart(2, '0');
        const hh = String(d.getHours()).padStart(2, '0');
        const min = String(d.getMinutes()).padStart(2, '0');
        return `${yyyy}-${mm}-${dd} ${hh}:${min}`;
    },

    getSemanticIcon(item) {
        if (item.isDirectory) {
            return 'folder';
        }
        const ext = (item.extension || '').toLowerCase();
        const mime = (item.mimeType || '').toLowerCase();

        if (mime.startsWith('video/') || ['mp4', 'mkv', 'webm', 'mov', 'avi', 'm4v'].includes(ext)) {
            return 'videocam';
        }
        if (mime.startsWith('audio/') || ['mp3', 'wav', 'flac', 'ogg', 'aac'].includes(ext)) {
            return 'musical-notes';
        }
        if (mime.startsWith('image/') || ['jpg', 'jpeg', 'png', 'gif', 'webp', 'svg'].includes(ext)) {
            return 'image';
        }
        if (['pdf'].includes(ext)) {
            return 'document-text';
        }
        if (['zip', 'rar', '7z', 'tar', 'gz'].includes(ext)) {
            return 'archive';
        }
        if (mime.startsWith('text/') || ['txt', 'md', 'json', 'js', 'html', 'css', 'py', 'java', 'xml'].includes(ext)) {
            return 'code-slash';
        }
        return 'document';
    },

    getIconColor(item) {
        if (item.isDirectory) {
            return '#f59e0b'; // Amber / Gold for folders
        }
        const ext = (item.extension || '').toLowerCase();
        const mime = (item.mimeType || '').toLowerCase();

        if (mime.startsWith('video/') || ['mp4', 'mkv', 'webm', 'mov', 'avi', 'm4v'].includes(ext)) {
            return '#ec4899'; // Vibrant Pink / Magenta for videos
        }
        if (mime.startsWith('audio/') || ['mp3', 'wav', 'flac', 'ogg', 'aac'].includes(ext)) {
            return '#a855f7'; // Purple for audio
        }
        if (mime.startsWith('image/') || ['jpg', 'jpeg', 'png', 'gif', 'webp', 'svg'].includes(ext)) {
            return '#10b981'; // Emerald Green for images
        }
        if (['pdf'].includes(ext)) {
            return '#ef4444'; // Red for PDF documents
        }
        if (['zip', 'rar', '7z', 'tar', 'gz'].includes(ext)) {
            return '#f97316'; // Orange for archives
        }
        if (mime.startsWith('text/') || ['txt', 'md', 'json', 'js', 'html', 'css', 'py', 'java', 'xml'].includes(ext)) {
            return '#3b82f6'; // Bright Blue for code and text
        }
        return '#9ca3af'; // Neutral Slate for other files
    },

    isVideo(item) {
        if (item.isDirectory) return false;
        const ext = (item.extension || '').toLowerCase();
        const mime = (item.mimeType || '').toLowerCase();
        return mime.startsWith('video/') || ['mp4', 'mkv', 'webm', 'mov', 'avi', 'm4v'].includes(ext);
    },

    isAudio(item) {
        if (!item || item.isDirectory) return false;
        const ext = (item.extension || '').toLowerCase();
        const mime = (item.mimeType || '').toLowerCase();
        return mime.startsWith('audio/') || ['mp3', 'wav', 'flac', 'ogg', 'aac', 'm4a', 'opus', 'wma'].includes(ext);
    },

    isPdf(item) {
        if (!item || item.isDirectory) return false;
        const ext = (item.extension || '').toLowerCase();
        const mime = (item.mimeType || '').toLowerCase();
        return mime === 'application/pdf' || ext === 'pdf';
    },

    isImage(item) {
        if (item.isDirectory) return false;
        const ext = (item.extension || '').toLowerCase();
        const mime = (item.mimeType || '').toLowerCase();
        return mime.startsWith('image/') || ['jpg', 'jpeg', 'png', 'gif', 'webp', 'svg', 'bmp', 'ico', 'avif'].includes(ext);
    },

    isDoubleClickNav() {
        try {
            const saved = localStorage.getItem('ui.nav:double_click_nav');
            if (saved !== null) {
                return saved === 'true';
            }
            const isTouchOrMobile = (typeof window !== 'undefined') && (
                window.innerWidth < 768 ||
                'ontouchstart' in window ||
                (navigator.maxTouchPoints && navigator.maxTouchPoints > 0)
            );
            return !isTouchOrMobile;
        } catch (_) {
            return false;
        }
    },

    isEditable(item) {
        if (item.isDirectory) return false;
        const ext = (item.extension || '').toLowerCase();
        const mime = (item.mimeType || '').toLowerCase();
        return mime.startsWith('text/') || mime === 'application/json' || mime === 'application/javascript'
            || ['txt', 'md', 'json', 'js', 'html', 'css', 'py', 'java', 'kt', 'xml', 'ini', 'conf', 'log', 'sh', 'yaml', 'yml'].includes(ext);
    },

    renderBreadcrumbs(onNavigate) {
        const list = document.getElementById('breadcrumbList');
        if (!list) return;

        list.innerHTML = '';

        // Root crumb - icon removed for clean vertical alignment
        const rootLi = document.createElement('li');
        rootLi.className = 'breadcrumb-item';
        if (!State.currentPath) {
            rootLi.className += ' active';
            rootLi.setAttribute('aria-current', 'page');
            rootLi.textContent = State.rootFolderName;
        } else {
            const rootA = document.createElement('a');
            rootA.href = '#';
            rootA.className = 'text-decoration-none';
            rootA.textContent = State.rootFolderName;
            rootA.addEventListener('click', (e) => {
                e.preventDefault();
                onNavigate('');
            });
            rootLi.appendChild(rootA);
        }
        list.appendChild(rootLi);

        if (State.currentPath) {
            const segments = State.currentPath.split('/');
            let accum = '';
            for (let i = 0; i < segments.length; i++) {
                const seg = segments[i];
                accum += (accum ? '/' : '') + seg;
                const li = document.createElement('li');
                li.className = 'breadcrumb-item';

                if (i === segments.length - 1) {
                    li.className += ' active text-truncate';
                    li.setAttribute('aria-current', 'page');
                    li.textContent = seg;
                    li.style.maxWidth = '220px';
                } else {
                    const navPath = accum;
                    const a = document.createElement('a');
                    a.href = '#';
                    a.className = 'text-decoration-none';
                    a.textContent = seg;
                    a.addEventListener('click', (e) => {
                        e.preventDefault();
                        onNavigate(navPath);
                    });
                    li.appendChild(a);
                }
                list.appendChild(li);
            }
        }
    },

    renderStatusbar() {
        const folderStats = document.getElementById('statusFolderStats');
        if (folderStats) {
            const fCount = State.meta.folderCount || 0;
            const fileCount = State.meta.fileCount || 0;
            const folderWord = fCount === 1 ? 'folder' : 'folders';
            const fileWord = fileCount === 1 ? 'file' : 'files';
            folderStats.textContent = `${fCount} ${folderWord}, ${fileCount} ${fileWord} (${this.formatBytes(State.meta.totalSize || 0)})`;
        }
    },

    updateSortIndicators() {
        ['name', 'type', 'size', 'lastModified'].forEach(field => {
            const indicator = document.getElementById(`sortIndicator${field.charAt(0).toUpperCase() + field.slice(1)}`);
            const th = document.querySelector(`th.sortable-header[data-sort="${field}"]`);
            if (indicator) {
                if (State.sortField === field) {
                    const iconName = State.sortOrder === 'asc' ? 'chevron-up' : 'chevron-down';
                    indicator.innerHTML = `<ion-icon name="${iconName}" aria-hidden="true"></ion-icon>`;
                    if (th) th.setAttribute('aria-sort', State.sortOrder === 'asc' ? 'ascending' : 'descending');
                } else {
                    indicator.innerHTML = '';
                    if (th) th.setAttribute('aria-sort', 'none');
                }
            }
        });
    },

    renderTable(onNavigate, onPlay, onEdit, onPreviewImage, onDelete, onRename, onContextMenu, onPlayAudio, onPreviewPdf) {
        const tbody = document.getElementById('fileTableBody');
        if (!tbody) return;

        this.updateSortIndicators();
        // update header select-all checkbox - rigid: only visible when >=1 selected
        const chkAll = document.getElementById('chkSelectAll');
        if (chkAll) {
            const allPaths = State.getFilteredItems().map(i => i.path);
            const selCount = allPaths.filter(p => State.selectedPaths.has(p)).length;
            chkAll.checked = allPaths.length > 0 && selCount === allPaths.length;
            chkAll.indeterminate = selCount > 0 && selCount < allPaths.length;
            chkAll.style.visibility = State.selectedPaths.size > 0 ? 'visible' : 'hidden';
        }

        const items = State.getFilteredItems();
        const isVideoGallery = State.activeCategory === 'video';
        tbody.closest('.portal-workspace').classList.toggle('video-gallery', isVideoGallery);
        this.renderFileEmptyState(items.length === 0);
        tbody.innerHTML = '';
        if (this._thumbObserver) {
            this._thumbObserver.disconnect();
            this._thumbObserver = null;
        }

        // Render Parent row if inside subfolder
        if (State.currentPath) {
            const trParent = document.createElement('tr');
            trParent.className = 'cursor-pointer';
            trParent.setAttribute('data-is-parent', 'true');
            trParent.innerHTML = `
                <td colspan="6" class="text-secondary fw-semibold">
                    <ion-icon name="arrow-up" class="me-2" aria-hidden="true"></ion-icon>
                    Parent Directory
                </td>
            `;

            // Single click selects parent directory row (or navigates up when double-click nav is off)
            trParent.addEventListener('click', (e) => {
                if (e.target.closest('.inline-rename-input') || e.target.closest('.table-action-group')) return;
                if (e.pointerType === 'touch' || !UI.isDoubleClickNav()) {
                    onNavigate(State.meta.parentPath || '');
                    return;
                }
                State.selectedPaths.clear();
                const allRows = tbody.querySelectorAll('tr');
                allRows.forEach(r => r.classList.remove('row-selected'));
                trParent.classList.add('row-selected');
                UI.updateSelectionUI();
            });

            // Double click opens parent directory
            trParent.addEventListener('dblclick', (e) => {
                if (e.target.closest('.inline-rename-input') || e.target.closest('.table-action-group')) return;
                const parent = State.meta.parentPath || '';
                onNavigate(parent);
            });
            tbody.appendChild(trParent);
        }

        if (items.length === 0) {
            window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
            return;
        }

        items.forEach(item => {
            const tr = document.createElement('tr');
            const isSelected = State.selectedPaths.has(item.path);
            tr.className = `align-middle cursor-pointer ${isSelected ? 'row-selected' : ''}`;
            tr.setAttribute('data-path', item.path);

            const iconName = this.getSemanticIcon(item);
            const iconColor = this.getIconColor(item);
            const isVideo = this.isVideo(item);
            const isAudio = this.isAudio(item);
            const isPdf = this.isPdf(item);
            const isImage = this.isImage(item);
            const isEditable = this.isEditable(item);
            const sizeStr = item.isDirectory ? '—' : this.formatBytes(item.size);
            const dateStr = this.formatDate(item.lastModified);
            const typeStr = item.isDirectory ? 'Directory' : (item.extension ? item.extension.toUpperCase() : 'File');

            const showThumb = isVideoGallery && isVideo;
            tr.classList.toggle('video-card', showThumb);
            const thumbUrl = `/api/thumbnail?path=${encodeURIComponent(item.path)}&w=640&v=${item.lastModified || 0}-${item.size || 0}`;
            const isFav = State.isFavorite(item.path);
            const nameMarkup = `
                    <span class="fw-bold text-body file-name-label">${this.escapeHtml(item.name)}</span>
                    <button type="button" class="btn btn-sm p-0 border-0 bg-transparent ms-2 star-btn ${isFav ? 'is-fav' : ''}" data-star-path="${this.escapeHtml(item.path)}" title="${isFav ? 'Unstar' : 'Star'}" aria-label="${isFav ? 'Unstar' : 'Star'} ${this.escapeHtml(item.name)}" aria-pressed="${isFav ? 'true' : 'false'}">
                        <ion-icon name="${isFav ? 'star' : 'star-outline'}" style="color:${isFav ? '#facc15' : '#6b7280'}; font-size:1rem;" aria-hidden="true"></ion-icon>
                    </button>`;

            tr.innerHTML = `
                <td class="text-center p-0" style="width:36px; vertical-align:middle; cursor:pointer; padding-left:5.5px !important; padding-right:0 !important;" data-icon-cell>
                    <div style="width:22px; height:22px; display:flex; align-items:center; justify-content:center; margin:0 auto;">
                        ${showThumb ? '' : `<ion-icon name="${iconName}" class="row-icon" style="color: ${iconColor}; font-size: 1.15rem; display:${isSelected ? 'none' : 'block'}; line-height:1;"></ion-icon>`}
                        <input type="checkbox" class="form-check-input row-chk m-0" aria-label="Select ${this.escapeHtml(item.name)}" data-path="${this.escapeHtml(item.path)}" ${isSelected ? 'checked' : ''} style="display:${isSelected ? 'block' : 'none'}; cursor:pointer; width:16px; height:16px; margin:0;">
                    </div>
                </td>
                <td class="text-truncate" style="max-width: 320px; padding-left:5.5px !important;" title="${this.escapeHtml(item.name)}" data-name-cell>
                    ${showThumb ? `
                        <button type="button" class="video-thumb-frame" data-thumb-src="${this.escapeHtml(thumbUrl)}" aria-label="Play ${this.escapeHtml(item.name)}">
                            <span class="video-thumb-shimmer" aria-hidden="true"></span>
                            <ion-icon name="play" class="video-thumb-fallback" aria-hidden="true"></ion-icon>
                            <img class="video-thumb-img" alt="" decoding="async" loading="lazy">
                        </button>
                        <div class="video-name-text">${nameMarkup}</div>` : nameMarkup}
                    <div class="file-summary-details text-secondary small">
                        <span>${this.escapeHtml(typeStr)}</span>
                        ${item.isDirectory ? '' : `<span>${sizeStr}</span>`}
                        <span>${dateStr}</span>
                    </div>
                </td>
                <td class="text-muted small text-nowrap" style="width: 100px;">
                    ${typeStr}
                </td>
                <td class="tabular-nums text-muted small text-nowrap" style="width: 110px;">
                    ${sizeStr}
                </td>
                <td class="tabular-nums text-muted small text-nowrap" style="width: 150px;">
                    ${dateStr}
                </td>
                <td class="text-end text-nowrap p-0" style="width: 175px;" data-actions-cell>
                    <div class="table-action-group">
                        <button type="button" class="table-action-btn file-more-btn" title="File actions" aria-label="Actions for ${this.escapeHtml(item.name)}" aria-controls="rowContextMenu" data-action="more">
                            <span aria-hidden="true">⋯</span>
                        </button>
                        ${isVideo ? `
                            <button type="button" class="table-action-btn table-action-btn-primary" title="Stream Video" aria-label="Stream ${this.escapeHtml(item.name)}" data-action="stream">
                                <ion-icon name="play" aria-hidden="true"></ion-icon>
                            </button>
                        ` : ''}
                        ${isAudio ? `
                            <button type="button" class="table-action-btn table-action-btn-primary" title="Play Audio" aria-label="Play ${this.escapeHtml(item.name)}" data-action="play-audio">
                                <ion-icon name="musical-notes" aria-hidden="true"></ion-icon>
                            </button>
                        ` : ''}
                        ${isPdf ? `
                            <button type="button" class="table-action-btn table-action-btn-primary" title="Preview PDF" aria-label="Preview PDF ${this.escapeHtml(item.name)}" data-action="preview-pdf">
                                <ion-icon name="document-text" aria-hidden="true"></ion-icon>
                            </button>
                        ` : ''}
                        ${isImage ? `
                            <button type="button" class="table-action-btn table-action-btn-primary" title="Preview Image" aria-label="Preview ${this.escapeHtml(item.name)}" data-action="preview-image">
                                <ion-icon name="eye" aria-hidden="true"></ion-icon>
                            </button>
                        ` : ''}
                        ${isEditable ? `
                            <button type="button" class="table-action-btn" title="Edit in Editor" aria-label="Edit ${this.escapeHtml(item.name)}" data-action="edit">
                                <ion-icon name="create" aria-hidden="true"></ion-icon>
                            </button>
                        ` : ''}
                        ${item.isDirectory ? `
                            <a href="/api/zip?path=${encodeURIComponent(item.path)}" class="table-action-btn" title="Download Folder as ZIP" aria-label="Download ${this.escapeHtml(item.name)} as ZIP">
                                <ion-icon name="archive" aria-hidden="true"></ion-icon>
                            </a>
                        ` : `
                            <a href="/api/stream?path=${encodeURIComponent(item.path)}&download=true" class="table-action-btn" title="Download File" aria-label="Download ${this.escapeHtml(item.name)}">
                                <ion-icon name="download" aria-hidden="true"></ion-icon>
                            </a>
                        `}
                        <button type="button" class="table-action-btn" title="Rename" aria-label="Rename ${this.escapeHtml(item.name)}" data-action="rename">
                            <ion-icon name="pencil" aria-hidden="true"></ion-icon>
                        </button>
                        <button type="button" class="table-action-btn table-action-btn-danger" title="Delete" aria-label="Delete ${this.escapeHtml(item.name)}" data-action="delete">
                            <ion-icon name="trash" aria-hidden="true"></ion-icon>
                        </button>
                    </div>
                </td>
            `;

            const openItem = () => {
                if (item.isDirectory) {
                    onNavigate(item.path);
                } else if (isVideo) {
                    onPlay(item.path, item.name);
                } else if (isAudio) {
                    if (onPlayAudio) onPlayAudio(item.path, item.name);
                } else if (isPdf) {
                    if (onPreviewPdf) onPreviewPdf(item.path, item.name);
                } else if (isImage) {
                    if (onPreviewImage) onPreviewImage(item.path, item.name);
                } else if (isEditable) {
                    onEdit(item.path, item.name);
                }
            };
            const isRowControl = (event) => event.target.closest('button, input, [data-icon-cell], .table-action-group');
            tr.addEventListener('click', (event) => {
                if (!isRowControl(event) && (event.pointerType === 'touch' || (item.isDirectory && !UI.isDoubleClickNav()))) {
                    openItem();
                }
            });
            tr.addEventListener('dblclick', (event) => {
                if (!isRowControl(event)) {
                    openItem();
                }
            });

            // Context menu right-click
            tr.addEventListener('contextmenu', (e) => {
                e.preventDefault();
                State.selectedPaths.clear();
                State.selectedPaths.add(item.path);
                UI.updateSelectionUI();
                if (onContextMenu) {
                    onContextMenu(e, item);
                }
            });

            // Action button delegates
            const actionsCell = tr.querySelector('[data-actions-cell]');
            if (actionsCell) actionsCell.addEventListener('click', (e) => e.stopPropagation());

            const thumbnail = tr.querySelector('.video-thumb-frame');
            if (thumbnail) thumbnail.addEventListener('click', openItem);

            const btnMore = tr.querySelector('[data-action="more"]');
            btnMore.addEventListener('click', (event) => {
                event.stopPropagation();
                const bounds = btnMore.getBoundingClientRect();
                if (onContextMenu) {
                    onContextMenu({ clientX: bounds.right, clientY: bounds.bottom, anchor: btnMore }, item);
                }
            });

            const btnStream = tr.querySelector('[data-action="stream"]');
            if (btnStream) btnStream.addEventListener('click', () => onPlay(item.path, item.name));

            const btnPlayAudio = tr.querySelector('[data-action="play-audio"]');
            if (btnPlayAudio && onPlayAudio) btnPlayAudio.addEventListener('click', () => onPlayAudio(item.path, item.name));

            const btnPreviewPdf = tr.querySelector('[data-action="preview-pdf"]');
            if (btnPreviewPdf && onPreviewPdf) btnPreviewPdf.addEventListener('click', () => onPreviewPdf(item.path, item.name));

            const btnPreviewImage = tr.querySelector('[data-action="preview-image"]');
            if (btnPreviewImage && onPreviewImage) btnPreviewImage.addEventListener('click', () => onPreviewImage(item.path, item.name));

            const btnEdit = tr.querySelector('[data-action="edit"]');
            if (btnEdit) btnEdit.addEventListener('click', () => onEdit(item.path, item.name));

            const btnRename = tr.querySelector('[data-action="rename"]');
            if (btnRename) btnRename.addEventListener('click', () => onRename(item.path, item.name));

            const btnDelete = tr.querySelector('[data-action="delete"]');
            if (btnDelete) btnDelete.addEventListener('click', () => onDelete(item.path, item.name));

            // Clever icon -> checkbox: click icon toggles selection, hover shows checkbox
            const iconCell = tr.querySelector('[data-icon-cell]');
            const rowIcon = iconCell ? iconCell.querySelector('.row-icon') : null;
            const chk = tr.querySelector('.row-chk');
            const syncIconChk = () => {
                const sel = State.selectedPaths.has(item.path);
                if (rowIcon) rowIcon.style.display = sel ? 'none' : 'block';
                if (chk) { chk.style.display = sel ? 'block' : 'none'; chk.checked = sel; }
            };
            if (iconCell) {
                // Never navigate from the checkbox square (single or double click) — selection only
                iconCell.addEventListener('dblclick', (e) => {
                    e.stopPropagation();
                });
                iconCell.addEventListener('click', (e) => {
                    e.stopPropagation();
                    if (State.selectedPaths.has(item.path)) State.selectedPaths.delete(item.path);
                    else State.selectedPaths.add(item.path);
                    syncIconChk();
                    tr.classList.toggle('row-selected', State.selectedPaths.has(item.path));
                    UI.updateSelectionUI();
                    window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
                });
                iconCell.addEventListener('mouseenter', () => {
                    if (!State.selectedPaths.has(item.path)) {
                        if (rowIcon) rowIcon.style.display = 'none';
                        if (chk) chk.style.display = 'block';
                    }
                });
                iconCell.addEventListener('mouseleave', () => {
                    if (!State.selectedPaths.has(item.path)) {
                        if (rowIcon) rowIcon.style.display = 'block';
                        if (chk) chk.style.display = 'none';
                    }
                });
            }
            if (chk) {
                chk.addEventListener('click', (e) => {
                    e.stopPropagation();
                    // sync is handled by iconCell click, but also handle direct checkbox click
                    if (chk.checked) State.selectedPaths.add(item.path);
                    else State.selectedPaths.delete(item.path);
                    syncIconChk();
                    tr.classList.toggle('row-selected', State.selectedPaths.has(item.path));
                    UI.updateSelectionUI();
                    window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
                });
            }
            // Star — favorites (only on hover, stays visible when fav) + pop effect
            const starBtn = tr.querySelector('.star-btn');
            if (starBtn) {
                starBtn.addEventListener('click', (e) => {
                    e.stopPropagation();
                    State.toggleFavorite(item.path);
                    State.pushRecent(item);
                    const nowFav = State.isFavorite(item.path);
                    starBtn.classList.toggle('is-fav', nowFav);
                    // build inner with ring for burst
                    starBtn.innerHTML = `<span class="fav-ring"></span><ion-icon name="${nowFav ? 'star' : 'star-outline'}" style="color:${nowFav ? '#facc15' : '#6b7280'}; font-size:1rem;"></ion-icon>`;
                    starBtn.title = nowFav ? 'Unstar' : 'Star';
                    starBtn.setAttribute('aria-label', `${nowFav ? 'Unstar' : 'Star'} ${item.name}`);
                    starBtn.setAttribute('aria-pressed', nowFav ? 'true' : 'false');
                    // particle burst + pop only when favouriting
                    if (nowFav) {
                        const rect = starBtn.getBoundingClientRect();
                        const particles = 10;
                        for (let i = 0; i < particles; i++) {
                            const p = document.createElement('span');
                            p.className = 'star-particle' + (i % 2 ? ' alt' : '');
                            const angle = (i / particles) * Math.PI * 2;
                            const dist = 14 + Math.random() * 10;
                            const tx = Math.cos(angle) * dist;
                            const ty = Math.sin(angle) * dist;
                            p.style.setProperty('--tx', tx + 'px');
                            p.style.setProperty('--ty', ty + 'px');
                            // stagger slightly
                            p.style.animationDelay = (i * 0.02) + 's';
                            starBtn.appendChild(p);
                            setTimeout(() => p.remove(), 700);
                        }
                        starBtn.classList.remove('fav-pop', 'fav-unpop');
                        void starBtn.offsetWidth;
                        starBtn.classList.add('fav-pop');
                        setTimeout(() => starBtn.classList.remove('fav-pop'), 500);
                    } else {
                        starBtn.classList.remove('fav-pop', 'fav-unpop');
                        void starBtn.offsetWidth;
                        starBtn.classList.add('fav-unpop');
                        setTimeout(() => starBtn.classList.remove('fav-unpop'), 260);
                    }
                    UI.showToast(nowFav ? 'Starred' : 'Unstarred', item.name, nowFav ? 'success' : 'secondary');
                    if (State.activeCategory === 'favorites' && !nowFav) {
                        setTimeout(() => UI.renderTable(onNavigate, onPlay, onEdit, onPreviewImage, onDelete, onRename, onContextMenu, onPlayAudio, onPreviewPdf), 120);
                    }
                });
            }

            tbody.appendChild(tr);
        });
        this.setupVideoThumbnails(tbody);
        // notify bulk bar
        window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
    },

    renderFileEmptyState(isEmpty) {
        const emptyState = document.getElementById('fileEmptyState');
        emptyState.closest('.portal-workspace').classList.toggle('has-empty-state', isEmpty);
        emptyState.classList.toggle('d-none', !isEmpty);
        if (!isEmpty) return;

        const categoryMessages = {
            favorites: ['star-outline', 'No starred files in this folder.'],
            recent: ['time', 'No recently opened files in this folder.'],
            video: ['videocam', 'No videos in this folder.'],
            document: ['document-text', 'No documents in this folder.'],
            image: ['image', 'No images in this folder.'],
            audio: ['musical-notes', 'No audio files in this folder.']
        };
        const [icon, message] = State.filterQuery.trim()
            ? ['search', 'No files found. Try a different search.']
            : categoryMessages[State.activeCategory] || ['folder-open', 'This folder is empty.'];
        emptyState.querySelector('ion-icon').name = icon;
        emptyState.lastElementChild.textContent = message;
    },

    setupVideoThumbnails(tbody) {
        const frames = Array.from(tbody.querySelectorAll('.video-thumb-frame[data-thumb-src]'));
        if (frames.length === 0) return;

        const load = (frame) => {
            if (frame.dataset.thumbLoading === '1') return;
            frame.dataset.thumbLoading = '1';
            const img = frame.querySelector('.video-thumb-img');
            if (!img) return;
            const done = () => frame.classList.add('is-loaded');
            const fail = () => frame.classList.add('is-failed');
            img.addEventListener('load', done, { once: true });
            img.addEventListener('error', fail, { once: true });
            img.src = frame.getAttribute('data-thumb-src');
            if (img.complete && img.naturalWidth > 0) done();
        };

        if (!('IntersectionObserver' in window)) {
            frames.forEach(load);
            return;
        }

        const observer = new IntersectionObserver((entries, obs) => {
            entries.forEach(entry => {
                if (!entry.isIntersecting) return;
                obs.unobserve(entry.target);
                load(entry.target);
            });
        }, { root: null, rootMargin: '240px 0px', threshold: 0.01 });
        this._thumbObserver = observer;
        frames.forEach(frame => observer.observe(frame));
    },

    renderSidebarStats() {
        const statsSummary = document.getElementById('sidebarStatsSummary');
        const statsBytes = document.getElementById('sidebarStatsBytes');
        const rootLabel = document.getElementById('sidebarRootLabel');

        if (statsSummary) {
            statsSummary.textContent = `${State.meta.folderCount} folders, ${State.meta.fileCount} files`;
        }
        if (statsBytes) {
            statsBytes.textContent = this.formatBytes(State.meta.totalSize);
        }
        if (rootLabel) {
            rootLabel.textContent = State.rootFolderName;
        }
    },

    showToast(title, message, variant = 'primary') {
        const container = document.getElementById('toastStack');
        if (!container) return;

        const toastEl = document.createElement('div');
        toastEl.className = 'toast align-items-center mb-2';
        toastEl.setAttribute('role', 'alert');
        toastEl.setAttribute('aria-live', 'assertive');
        toastEl.setAttribute('aria-atomic', 'true');

        let accentColor = '#0d6efd';
        if (variant === 'danger') accentColor = '#dc3545';
        else if (variant === 'success') accentColor = '#198754';
        else if (variant === 'warning') accentColor = '#ffc107';

        toastEl.style.borderLeft = `3px solid ${accentColor}`;

        toastEl.innerHTML = `
            <div class="d-flex align-items-start justify-content-between p-3">
                <div class="toast-body p-0 pe-3 text-white">
                    <div class="fw-bold fs-6 mb-1 text-truncate" style="color: ${accentColor}; font-size: 0.95rem !important;">
                        ${this.escapeHtml(title)}
                    </div>
                    <div class="small lh-sm" style="color: rgba(255, 255, 255, 0.85); font-size: 0.825rem;">
                        ${this.escapeHtml(message)}
                    </div>
                </div>
                <button type="button" class="btn-close btn-close-white ms-auto mt-0" data-bs-dismiss="toast" aria-label="Close"></button>
            </div>
        `;

        container.appendChild(toastEl);
        if (window.bootstrap && window.bootstrap.Toast) {
            const bsToast = new window.bootstrap.Toast(toastEl, { delay: 3500 });
            toastEl.addEventListener('hide.bs.toast', () => {
                toastEl.classList.add('toast-slide-out');
            });
            toastEl.addEventListener('hidden.bs.toast', () => {
                toastEl.remove();
            });
            bsToast.show();
        } else {
            toastEl.classList.add('show');
            setTimeout(() => {
                toastEl.classList.add('toast-slide-out');
                setTimeout(() => toastEl.remove(), 200);
            }, 3500);
        }
    },

    triggerCopyFeedback(buttonEl, originalHtml) {
        if (!buttonEl) return;
        buttonEl.innerHTML = '<ion-icon name="checkmark-outline" class="text-success"></ion-icon> Copied';
        buttonEl.classList.add('btn-success-subtle');
        setTimeout(() => {
            buttonEl.innerHTML = originalHtml;
            buttonEl.classList.remove('btn-success-subtle');
        }, 1800);
    },

    updateSelectionUI() {
        const rows = document.querySelectorAll('#fileTableBody tr[data-path]');
        rows.forEach(row => {
            const path = row.getAttribute('data-path');
            if (path && State.selectedPaths.has(path)) {
                row.classList.add('row-selected');
            } else {
                row.classList.remove('row-selected');
            }
        });
        if (State.selectedPaths.size > 0) {
            document.querySelector('#fileTableBody tr[data-is-parent]')?.classList.remove('row-selected');
        }
    },

    showPropertiesModal(item) {
        const modalEl = document.getElementById('propertiesModal');
        if (!modalEl) return;

        const propTitleText = document.getElementById('propTitleText');
        const propTypeIcon = document.getElementById('propTypeIcon');
        const propName = document.getElementById('propName');
        const propTypeDesc = document.getElementById('propTypeDesc');
        const propLocation = document.getElementById('propLocation');
        const propSize = document.getElementById('propSize');
        const propContains = document.getElementById('propContains');
        const propModified = document.getElementById('propModified');

        if (item) {
            // Specific item (file or folder)
            const iconName = this.getSemanticIcon(item);
            const iconColor = this.getIconColor(item);
            const isDir = item.isDirectory;
            const parentDir = item.path.includes('/') ? item.path.substring(0, item.path.lastIndexOf('/')) : '/ (Root)';

            if (propTitleText) propTitleText.textContent = isDir ? 'Folder Properties' : 'File Properties';
            if (propTypeIcon) {
                propTypeIcon.setAttribute('name', iconName);
                propTypeIcon.style.color = iconColor;
            }
            if (propName) propName.textContent = item.name;
            if (propTypeDesc) {
                propTypeDesc.textContent = isDir ? 'Folder' : `${(item.extension || 'file').toUpperCase()} File (${item.mimeType || 'unknown'})`;
            }
            if (propLocation) propLocation.textContent = parentDir || '/';
            if (propSize) propSize.textContent = isDir ? '—' : `${this.formatBytes(item.size)} (${item.size || 0} bytes)`;
            if (propContains) propContains.textContent = isDir ? 'Subdirectory item' : 'Single file';
            if (propModified) propModified.textContent = this.formatDate(item.lastModified);
        } else {
            // Current Directory properties
            const curPath = State.currentPath;
            const curName = State.meta.currentName || (curPath ? curPath.split('/').pop() : State.rootFolderName);
            const parentDir = curPath.includes('/') ? curPath.substring(0, curPath.lastIndexOf('/')) : (curPath ? '/ (Root)' : 'Server Root');
            const totalSize = State.meta.totalSize || 0;
            const fCount = State.meta.folderCount || 0;
            const fileCount = State.meta.fileCount || 0;

            if (propTitleText) propTitleText.textContent = 'Directory Properties';
            if (propTypeIcon) {
                propTypeIcon.setAttribute('name', 'folder');
                propTypeIcon.style.color = '#f59e0b';
            }
            if (propName) propName.textContent = curName;
            if (propTypeDesc) propTypeDesc.textContent = 'Folder';
            if (propLocation) propLocation.textContent = parentDir || '/';
            if (propSize) propSize.textContent = `${this.formatBytes(totalSize)} (${totalSize} bytes)`;
            if (propContains) propContains.textContent = `${fCount} folder(s), ${fileCount} file(s)`;
            if (propModified) propModified.textContent = '—';
        }

        if (window.bootstrap && window.bootstrap.Modal) {
            const modal = window.bootstrap.Modal.getOrCreateInstance(modalEl);
            modal.show();
        }
    },

    confirmAction({ title = 'Confirm Action', message = '', confirmText = 'Confirm', variant = 'danger' } = {}) {
        const modalEl = document.getElementById('confirmActionModal');
        const titleEl = document.getElementById('confirmActionTitle');
        const msgEl = document.getElementById('confirmActionMessage');
        const btnConfirm = document.getElementById('btnConfirmAction');
        if (!modalEl || !btnConfirm || !window.bootstrap || !window.bootstrap.Modal) {
            return Promise.resolve(window.confirm(message || title));
        }

        if (titleEl) {
            titleEl.textContent = title;
            titleEl.className = `modal-title fs-6 text-${variant === 'warning' ? 'warning' : variant === 'primary' ? 'primary' : 'danger'}`;
        }
        if (msgEl) msgEl.textContent = message;
        btnConfirm.textContent = confirmText;
        btnConfirm.className = `btn btn-sm btn-${variant}`;

        return new Promise((resolve) => {
            const modal = window.bootstrap.Modal.getOrCreateInstance(modalEl);
            let settled = false;
            const cleanup = () => {
                btnConfirm.removeEventListener('click', onConfirm);
                modalEl.removeEventListener('hidden.bs.modal', onHidden);
            };
            const onConfirm = () => {
                if (settled) return;
                settled = true;
                cleanup();
                modal.hide();
                resolve(true);
            };
            const onHidden = () => {
                if (settled) return;
                settled = true;
                cleanup();
                resolve(false);
            };
            btnConfirm.addEventListener('click', onConfirm);
            modalEl.addEventListener('hidden.bs.modal', onHidden);
            modal.show();
        });
    },

    escapeHtml(str) {
        if (!str) return '';
        return String(str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#039;');
    }
};
