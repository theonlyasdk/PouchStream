/**
 * PouchStream Movie Mode renderer.
 * Builds the cinematic hero, rails, grids, and detail sections from real files.
 */
import { formatBytes, formatDate, formatDuration, findVideo } from './movieModeData.js?v=3';

function escapeHtml(value) {
    return String(value ?? '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

function folderLabel(data) {
    return data.path ? data.path : 'Library root';
}

function eyebrowText(feature, data) {
    if (feature.position > 0 && !feature.watched) return 'Continue watching';
    if (data.recentlyAdded?.[0]?.path === feature.path) return 'Latest in folder';
    if (feature.favorite) return 'In My List';
    if ((data.recentlyAdded?.length || 0) > 1) return 'Recently added';
    return 'Movie Mode';
}

function formatLabel(item) {
    const extension = String(item.extension || '').toUpperCase();
    return extension || 'Video';
}

function cardMeta(item) {
    const bits = [formatLabel(item), formatBytes(item.size)];
    if (item.position > 0 && !item.watched) {
        bits.push(`Resume ${formatDuration(item.position)}`);
    }
    return bits.join(' · ');
}

function cardMarkup(item) {
    const progress = item.progressRatio > 0 && !item.watched
        ? `<span class="mm-card-progress" aria-hidden="true"><span style="width:${Math.round(item.progressRatio * 100)}%"></span></span>`
        : '';
    const favorite = item.favorite
        ? '<span class="mm-card-favorite" title="In My List"><i data-lucide="star" aria-hidden="true"></i></span>'
        : '';

    return `
        <button type="button" class="mm-card" data-mm-select="${escapeHtml(item.path)}" aria-label="View details for ${escapeHtml(item.title)}">
            <span class="mm-card-art">
                <img src="${escapeHtml(item.thumbnail)}" alt="" loading="lazy" decoding="async" data-mm-thumb>
                <span class="mm-card-fallback" aria-hidden="true"><i data-lucide="film"></i></span>
                <span class="mm-card-play" aria-hidden="true"><i data-lucide="play"></i></span>
                ${favorite}
                ${progress}
            </span>
            <span class="mm-card-copy">
                <span class="mm-card-title" title="${escapeHtml(item.name)}">${escapeHtml(item.title)}</span>
                <span class="mm-card-meta">${escapeHtml(cardMeta(item))}</span>
            </span>
        </button>`;
}

function railMarkup(title, items, tabTarget) {
    if (!items.length) return '';
    const heading = tabTarget
        ? `<h2 class="mm-rail-title"><button type="button" class="mm-rail-link" data-mm-tab="${tabTarget}" aria-label="View all ${escapeHtml(title)}"><span>${escapeHtml(title)}</span><i data-lucide="chevron-right" class="mm-rail-chevron" aria-hidden="true"></i></button></h2>`
        : `<h2>${escapeHtml(title)}</h2>`;
    return `
        <section class="mm-rail" aria-label="${escapeHtml(title)}">
            <div class="mm-rail-head">
                ${heading}
            </div>
            <div class="mm-row">${items.map(cardMarkup).join('')}</div>
        </section>`;
}

function sortOptionMarkup(value, label, activeField, activeOrder) {
    const selected = value === activeField;
    const direction = (order, icon) => {
        const active = selected && activeOrder === order;
        return `<button type="button" class="mm-sort-dir${active ? ' is-active' : ''}" data-mm-sort-dir="${order}" data-mm-sort-dir-field="${value}" aria-label="Sort ${escapeHtml(label)} ${order === 'asc' ? 'ascending' : 'descending'}" aria-pressed="${active ? 'true' : 'false'}"><i data-lucide="${icon}" aria-hidden="true"></i></button>`;
    };
    return `
        <div class="mm-sort-option-row${selected ? ' is-selected' : ''}" role="none">
            <button type="button" class="mm-sort-option${selected ? ' is-selected' : ''}" data-mm-sort-field="${value}" role="menuitemradio" aria-checked="${selected ? 'true' : 'false'}">${label}</button>
            <span class="mm-sort-arrows">
                ${direction('asc', 'chevron-up')}
                ${direction('desc', 'chevron-down')}
            </span>
        </div>`;
}

function sortControlMarkup(viewState) {
    const field = viewState.sortField || 'name';
    const order = viewState.sortOrder || 'asc';
    return `
        <div class="mm-sort" data-mm-sort>
            <button type="button" class="mm-sort-btn" data-mm-sort-toggle aria-expanded="false" aria-haspopup="menu" title="Sort videos" aria-label="Sort videos">
                <i data-lucide="arrow-up-down" aria-hidden="true"></i>
                <span>Sort</span>
            </button>
            <div class="mm-sort-menu d-none" data-mm-sort-menu role="menu" aria-label="Sort videos">
                <div class="mm-sort-group">
                    <p class="mm-sort-label">Sort by</p>
                    <div class="mm-sort-options">
                        ${sortOptionMarkup('name', 'Name', field, order)}
                        ${sortOptionMarkup('type', 'Type', field, order)}
                        ${sortOptionMarkup('size', 'Size', field, order)}
                        ${sortOptionMarkup('modified', 'Last Modified', field, order)}
                    </div>
                </div>
                <div class="mm-sort-actions">
                    <button type="button" class="mm-sort-action" data-mm-sort-clear>Clear</button>
                    <button type="button" class="mm-sort-action mm-sort-action--apply" data-mm-sort-apply>Apply</button>
                </div>
            </div>
        </div>`;
}

function gridMarkup(title, items, emptyTitle, emptyCopy, emptyTab, viewState) {
    if (!items.length) {
        return emptyState(emptyTitle, emptyCopy, emptyTab);
    }
    const sortedItems = sortVideos(items, viewState.sortField || 'name', viewState.sortOrder || 'asc');
    return `
        <section class="mm-rail mm-grid-section" aria-label="${escapeHtml(title)}">
            <div class="mm-rail-head">
                <h2>${escapeHtml(title)}</h2>
                <div class="mm-grid-tools">
                    <span class="mm-count">${sortedItems.length} ${sortedItems.length === 1 ? 'video' : 'videos'}</span>
                    ${sortControlMarkup(viewState)}
                </div>
            </div>
            <div class="mm-grid">${sortedItems.map(cardMarkup).join('')}</div>
        </section>`;
}

function folderMarkup(folder) {
    return `
        <button type="button" class="mm-folder-card" data-mm-folder="${escapeHtml(folder.path)}" aria-label="Open collection ${escapeHtml(folder.name)}">
            <span class="mm-folder-icon" aria-hidden="true"><i data-lucide="folder"></i></span>
            <span class="mm-folder-copy">
                <span class="mm-folder-name" title="${escapeHtml(folder.name)}">${escapeHtml(folder.name)}</span>
                <span class="mm-folder-meta">Collection</span>
            </span>
            <i data-lucide="chevron-right" class="mm-folder-arrow" aria-hidden="true"></i>
        </button>`;
}

function foldersMarkup(folders) {
    if (!folders.length) return '';
    return `
        <section class="mm-rail" aria-label="Collections">
            <div class="mm-rail-head"><h2>Collections</h2></div>
            <div class="mm-folders">${folders.map(folderMarkup).join('')}</div>
        </section>`;
}

function emptyState(title, copy, tabTarget) {
    const action = tabTarget
        ? `<button type="button" class="mm-btn mm-btn-secondary" data-mm-tab="${tabTarget}">Browse all videos</button>`
        : '';
    return `
        <div class="mm-state mm-state-empty">
            <i data-lucide="film" class="mm-state-icon" aria-hidden="true"></i>
            <h2>${escapeHtml(title)}</h2>
            <p>${escapeHtml(copy)}</p>
            ${action}
        </div>`;
}

function overviewMarkup(feature, data) {
    if (!feature) return '';
    const bits = [formatLabel(feature), formatBytes(feature.size), `Modified ${formatDate(feature.lastModified)}`];
    if (feature.position > 0 && !feature.watched) {
        bits.push(`Resume ${formatDuration(feature.position)}`);
    }
    if (feature.favorite) {
        bits.push('In My List');
    }
    return `
        <section class="mm-overview" aria-label="Video details">
            <div class="mm-overview-copy">
                <h2>Overview</h2>
                <p>${escapeHtml(bits.join(' · '))}</p>
            </div>
            <div class="mm-facts-wrap">
                <h2>File details</h2>
                <dl class="mm-facts">
                    <div><dt>File</dt><dd title="${escapeHtml(feature.name)}">${escapeHtml(feature.name)}</dd></div>
                    <div><dt>Format</dt><dd>${escapeHtml(formatLabel(feature))}</dd></div>
                    <div><dt>Size</dt><dd>${escapeHtml(formatBytes(feature.size))}</dd></div>
                    <div><dt>Folder</dt><dd>${escapeHtml(folderLabel(data))}</dd></div>
                    <div><dt>Modified</dt><dd>${escapeHtml(formatDate(feature.lastModified))}</dd></div>
                    ${feature.position > 0 && !feature.watched
                        ? `<div><dt>Resume point</dt><dd>${escapeHtml(formatDuration(feature.position))}</dd></div>`
                        : ''}
                </dl>
            </div>
        </section>`;
}

function heroMarkup(feature, data) {
    if (!feature) return '';
    const primaryLabel = feature.position > 0 && !feature.watched
        ? `Resume ${formatDuration(feature.position)}`
        : 'Play';
    const favoriteLabel = feature.favorite ? 'In My List' : 'Add to My List';
    const favoriteIcon = feature.favorite ? 'check' : 'plus';
    const resumeLine = feature.position > 0 && !feature.watched
        ? `<span>${escapeHtml(formatDuration(feature.position))} watched</span>`
        : '';

    return `
        <section class="mm-hero" aria-label="Featured video">
            <div class="mm-hero-media">
                <img class="mm-hero-img" src="${escapeHtml(feature.heroThumbnail || feature.thumbnail)}" alt="" decoding="async" data-mm-hero-img>
                <span class="mm-hero-fallback" aria-hidden="true"></span>
            </div>
            <div class="mm-hero-shade" aria-hidden="true"></div>
            <div class="mm-hero-inner">
                <p class="mm-eyebrow">${escapeHtml(eyebrowText(feature, data))}</p>
                <h1 tabindex="-1">${escapeHtml(feature.title)}</h1>
                <div class="mm-meta-row">
                    <span>${escapeHtml(formatLabel(feature))}</span>
                    <span class="mm-meta-dot" aria-hidden="true"></span>
                    <span>${escapeHtml(formatBytes(feature.size))}</span>
                    <span class="mm-meta-dot" aria-hidden="true"></span>
                    <span>${escapeHtml(formatDate(feature.lastModified))}</span>
                    ${resumeLine ? `<span class="mm-meta-dot" aria-hidden="true"></span>${resumeLine}` : ''}
                </div>
                <div class="mm-hero-actions">
                    <button type="button" class="mm-btn mm-btn-primary" data-mm-play>
                        <i data-lucide="play" aria-hidden="true"></i>
                        <span>${escapeHtml(primaryLabel)}</span>
                    </button>
                    <button type="button" class="mm-btn mm-btn-secondary${feature.favorite ? ' is-active' : ''}" data-mm-favorite>
                        <i data-lucide="${favoriteIcon}" aria-hidden="true"></i>
                        <span>${escapeHtml(favoriteLabel)}</span>
                    </button>
                </div>
            </div>
        </section>`;
}

function parentBarMarkup(data) {
    if (!data.path) return '';
    return `
        <div class="mm-library-bar">
            <button type="button" class="mm-back" data-mm-parent>
                <i data-lucide="chevron-left" aria-hidden="true"></i>
                <span>Parent folder</span>
            </button>
            <span class="mm-library-path">${escapeHtml(data.path)}</span>
        </div>`;
}

function sortVideos(items, field, order) {
    const factor = order === 'desc' ? -1 : 1;
    const byTitle = (a, b) => a.title.localeCompare(b.title, undefined, { numeric: true, sensitivity: 'base' });
    return [...items].sort((a, b) => {
        let diff = 0;
        if (field === 'type') {
            diff = formatLabel(a).localeCompare(formatLabel(b), undefined, { sensitivity: 'base' });
        } else if (field === 'size') {
            diff = (Number(a.size) || 0) - (Number(b.size) || 0);
        } else if (field === 'modified') {
            diff = (Number(a.lastModified) || 0) - (Number(b.lastModified) || 0);
        } else {
            diff = byTitle(a, b);
        }
        return (diff || byTitle(a, b)) * factor;
    });
}

function filterVideos(data, viewState) {
    let list = data.videos;
    if (viewState.tab === 'recent') list = data.recentlyAdded;
    if (viewState.tab === 'favorites') list = data.favorites;

    const query = viewState.query.trim().toLowerCase();
    if (query) {
        list = list.filter(item =>
            item.title.toLowerCase().includes(query) ||
            item.name.toLowerCase().includes(query) ||
            item.path.toLowerCase().includes(query)
        );
    }
    return list;
}

function contentBody(data, viewState, feature) {
    const query = viewState.query.trim();

    if (query) {
        const results = filterVideos(data, viewState);
        if (!results.length) {
            return `
                <div class="mm-state mm-state-empty">
                    <i data-lucide="search" class="mm-state-icon" aria-hidden="true"></i>
                    <h2>No matches for “${escapeHtml(query)}”</h2>
                    <p>Try a shorter title or a different file name.</p>
                    <button type="button" class="mm-btn mm-btn-secondary" data-mm-clear-search>Clear search</button>
                </div>`;
        }
        return gridMarkup(`Search results for “${query}”`, results, '', '', null, viewState);
    }

    if (viewState.tab === 'movies') {
        return gridMarkup('All videos', data.allVideos, 'No videos here', 'This folder does not contain any playable videos yet.', null, viewState);
    }
    if (viewState.tab === 'recent') {
        return gridMarkup('Recently added', data.recentlyAdded, 'No recently added videos', 'Videos will appear here once they are added to this folder.', 'movies', viewState);
    }
    if (viewState.tab === 'favorites') {
        return gridMarkup('My List', data.favorites, 'Your list is empty', 'Use the Add to My List button on a video to save it here.', 'movies', viewState);
    }

    if (!data.videos.length) {
        const empty = data.folders.length
            ? `<div class="mm-empty-inline"><i data-lucide="film" aria-hidden="true"></i><div><h2>No videos in this folder</h2><p>Open a collection below to find videos.</p></div></div>`
            : emptyState('No videos in this folder', 'Add videos to this folder, or exit Movie Mode to browse the rest of your library.', null);
        return `${empty}${foldersMarkup(data.folders)}`;
    }

    return [
        overviewMarkup(feature, data),
        railMarkup('Continue watching', data.continueWatching, null),
        railMarkup('Recently added', data.recentlyAdded, 'recent'),
        railMarkup('My List', data.favorites, 'favorites'),
        railMarkup('All videos', data.allVideos, 'movies'),
        foldersMarkup(data.folders)
    ].join('');
}

export function renderMovieModeContent(container, data, viewState) {
    if (!container) return;
    const feature = findVideo(data, viewState.selectedPath) || data.feature;
    const body = contentBody(data, viewState, feature);
    const hero = viewState.query.trim() ? '' : heroMarkup(feature, data);
    container.innerHTML = `${hero}${parentBarMarkup(data)}<div class="mm-content">${body}</div>`;
    container.classList.toggle('has-hero', !!hero);
    hydrateMedia(container);
}

function hydrateMedia(root) {
    root.querySelectorAll('img[data-mm-hero-img]').forEach(img => {
        const markLoaded = () => img.classList.add('is-loaded');
        const markMissing = () => {
            img.classList.add('is-missing');
            img.closest('.mm-hero-media')?.classList.add('is-missing');
        };
        if (img.complete) {
            if (img.naturalWidth > 0) markLoaded();
            else markMissing();
        } else {
            img.addEventListener('load', markLoaded, { once: true });
            img.addEventListener('error', markMissing, { once: true });
        }
    });
    root.querySelectorAll('img[data-mm-thumb]').forEach(img => {
        const markMissing = () => {
            const media = img.closest('.mm-card-art, .mm-hero-media');
            if (media) media.classList.add('is-missing');
            img.removeEventListener('error', markMissing);
        };
        if (img.complete && img.naturalWidth === 0) markMissing();
        else img.addEventListener('error', markMissing);
    });
}
