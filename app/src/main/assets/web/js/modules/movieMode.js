/**
 * PouchStream Movie Mode controller.
 * Full-page cinematic library: open/close, data loading, navigation, playback.
 */
import { Editor } from '../editor.js?v=3';
import { Player } from '../player.js?v=3';
import { ImageViewer } from '../imageViewer.js?v=3';
import { PdfViewer } from '../pdfViewer.js?v=3';
import { AudioPlayer } from '../audioPlayer.js?v=3';
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';
import { loadMovieLibrary, findVideo } from './movieModeData.js?v=3';
import { renderMovieModeContent } from './movieModeRender.js?v=3';

const viewState = {
    tab: 'home',
    query: '',
    selectedPath: null,
    sortField: 'name',
    sortOrder: 'asc'
};

let active = false;
let bound = false;
let folderPath = '';
let library = null;
let loadToken = 0;
let previousFocus = null;
let pendingPlayerReturn = false;
const supportsScrollTimeline = typeof CSS !== 'undefined' && typeof CSS.supports === 'function' && CSS.supports('animation-timeline', 'scroll()');
let scrollFadeObservers = [];

function clearHorizontalScrollFades() {
    scrollFadeObservers.forEach(observer => observer.disconnect());
    scrollFadeObservers = [];
}

function observeHorizontalScroller(scroller) {
    const items = [...scroller.children].filter(el => !el.classList.contains('mm-nav-indicator'));
    const first = items[0];
    const last = items[items.length - 1];
    if (!first || !last) return;

    const observer = new IntersectionObserver(entries => {
        for (const { target, intersectionRatio } of entries) {
            if (target === first) scroller.classList.toggle('more-start', intersectionRatio < 1);
            if (target === last) scroller.classList.toggle('more-end', intersectionRatio < 1);
        }
    }, { root: scroller, threshold: 1, rootMargin: '1px' });

    observer.observe(first);
    if (last !== first) observer.observe(last);
    scrollFadeObservers.push(observer);
}

function renderLucideIcons(scope = rootEl()) {
    if (!scope || typeof window.lucide?.createIcons !== 'function') return;
    window.lucide.createIcons({
        root: scope,
        attrs: {
            'aria-hidden': 'true',
            'stroke-width': '2'
        }
    });
}

function syncHorizontalScrollFades() {
    if (supportsScrollTimeline) return;
    clearHorizontalScrollFades();
    const root = rootEl();
    if (!root) return;
    root.querySelectorAll('.mm-nav, .mm-row, .mm-folders').forEach(observeHorizontalScroller);
}

function rootEl() {
    return document.getElementById('contentMovieModeView');
}

function contentEl() {
    return document.getElementById('movieModeContent');
}

function updateScrollEffects() {
    const content = contentEl();
    if (!content) return;
    const header = document.querySelector('.mm-header');
    if (header) header.classList.toggle('is-scrolled', content.scrollTop > 6);
}

function searchEl() {
    return document.getElementById('movieModeSearch');
}

function syncSearchInput() {
    const search = searchEl();
    if (!search) return;
    if (search.value !== viewState.query) search.value = viewState.query;
    search.closest('.mm-search')?.classList.toggle('has-value', !!viewState.query);
}

function closeSortMenus(exceptRoot = null) {
    document.querySelectorAll('[data-mm-sort-menu]').forEach(menu => {
        if (exceptRoot && menu.closest('[data-mm-sort]') === exceptRoot) return;
        menu.classList.add('d-none');
        const button = menu.closest('[data-mm-sort]')?.querySelector('[data-mm-sort-toggle]');
        if (button) button.setAttribute('aria-expanded', 'false');
    });
}

function toggleSortMenu(button) {
    const menu = button.closest('[data-mm-sort]')?.querySelector('[data-mm-sort-menu]');
    if (!menu) return;
    const willOpen = menu.classList.contains('d-none');
    closeSortMenus();
    menu.classList.remove('opens-up');
    menu.classList.toggle('d-none', !willOpen);
    button.setAttribute('aria-expanded', willOpen ? 'true' : 'false');
    if (willOpen) {
        const content = contentEl();
        const bounds = content?.getBoundingClientRect();
        if (bounds && menu.getBoundingClientRect().bottom > bounds.bottom - 12) {
            menu.classList.add('opens-up');
        }
        const initialFocus = menu.querySelector('.mm-sort-option.is-selected') || menu.querySelector('[data-mm-sort-field]');
        initialFocus?.focus({ preventScroll: true });
    }
}

function closeOtherViewers() {
    try {
        if (document.fullscreenElement || document.webkitFullscreenElement || document.mozFullScreenElement) {
            const exit = document.exitFullscreen || document.webkitExitFullscreen || document.mozCancelFullScreen;
            if (exit) {
                const p = exit.call(document);
                if (p && p.catch) p.catch(() => {});
            }
        }
    } catch (_) {}
    Editor.close();
    Player.stop();
    ImageViewer.close();
    PdfViewer.close();
    if (typeof AudioPlayer !== 'undefined' && AudioPlayer.closeVisualizer) AudioPlayer.closeVisualizer(true);
}

function updateHeaderState() {
    const buttons = [...document.querySelectorAll('.mm-nav-link[data-mm-tab]')];
    let activeButton = null;
    buttons.forEach(button => {
        const isActive = button.getAttribute('data-mm-tab') === viewState.tab;
        button.classList.toggle('is-active', isActive);
        if (isActive) {
            button.setAttribute('aria-current', 'page');
            activeButton = button;
        } else {
            button.removeAttribute('aria-current');
        }
    });

    const indicator = document.querySelector('.mm-nav-indicator');
    if (!indicator || !activeButton) return;
    indicator.style.width = `${activeButton.offsetWidth}px`;
    indicator.style.transform = `translateX(${activeButton.offsetLeft}px)`;
}

function showLoading() {
    const content = contentEl();
    if (!content) return;
    content.classList.remove('has-hero');
    content.scrollTop = 0;
    updateScrollEffects();
    content.innerHTML = `
        <div class="mm-state">
            <span class="mm-spinner" aria-hidden="true"></span>
            <p>Loading your library…</p>
        </div>`;
}

function showError(error) {
    const content = contentEl();
    if (!content) return;
    content.classList.remove('has-hero');
    content.scrollTop = 0;
    updateScrollEffects();
    content.innerHTML = `
        <div class="mm-state mm-state-empty">
            <i data-lucide="alert-circle" class="mm-state-icon" aria-hidden="true"></i>
            <h2>Could not load this folder</h2>
            <p>${escapeText(error?.message || 'The library could not be read.')}</p>
            <button type="button" class="mm-btn mm-btn-secondary" data-mm-retry>Try again</button>
        </div>`;
    renderLucideIcons(content);
}

function escapeText(value) {
    return String(value ?? '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

async function loadLibrary(path, options = {}) {
    const token = ++loadToken;
    showLoading();
    try {
        const data = await loadMovieLibrary(path);
        if (!active || token !== loadToken) return;
        library = data;
        folderPath = data.path;
        if (options.focusContent) {
            const content = contentEl();
            if (content) content.focus({ preventScroll: true });
        }
        render();
    } catch (error) {
        if (!active || token !== loadToken) return;
        library = null;
        showError(error);
    }
}

function render(options = {}) {
    const content = contentEl();
    if (!content || !library) return;
    updateHeaderState();
    syncSearchInput();
    renderMovieModeContent(content, library, viewState);
    renderLucideIcons(content);
    content.scrollTop = 0;
    updateScrollEffects();
    syncHorizontalScrollFades();
    if (options.focusContent) content.focus({ preventScroll: true });
}

function currentFeature() {
    if (!library) return null;
    return findVideo(library, viewState.selectedPath) || library.feature;
}

function playFeature() {
    const feature = currentFeature();
    if (!feature) return;
    closeMovieModeView({ restoreFocus: false });
    pendingPlayerReturn = true;
    Player.play(feature.path, feature.name);
}

function toggleFavorite() {
    const feature = currentFeature();
    if (!feature) return;
    State.toggleFavorite(feature.path);
    const isFavorite = State.isFavorite(feature.path);
    if (library) {
        library.videos.forEach(item => { item.favorite = State.isFavorite(item.path); });
        library.favorites = library.allVideos.filter(item => State.isFavorite(item.path));
    }
    if (UI && typeof UI.showToast === 'function') {
        UI.showToast('My List', isFavorite ? `Added “${feature.title}”` : `Removed “${feature.title}”`, 'success');
    }
    render();
}

function navigateToFolder(path) {
    viewState.selectedPath = null;
    viewState.query = '';
    syncSearchInput();
    loadLibrary(path, { focusContent: true });
}

function setSortMenuSelection(menu, field, order) {
    if (!menu) return;
    menu.querySelectorAll('[data-mm-sort-field]').forEach(option => {
        const selected = option.getAttribute('data-mm-sort-field') === field;
        option.classList.toggle('is-selected', selected);
        option.setAttribute('aria-checked', selected ? 'true' : 'false');
        option.closest('.mm-sort-option-row')?.classList.toggle('is-selected', selected);
    });
    menu.querySelectorAll('[data-mm-sort-dir]').forEach(button => {
        const active = button.getAttribute('data-mm-sort-dir-field') === field &&
            button.getAttribute('data-mm-sort-dir') === order;
        button.classList.toggle('is-active', active);
        button.setAttribute('aria-pressed', active ? 'true' : 'false');
    });
}

function handleClick(event) {
    if (!active) return;
    const target = event.target;
    const sortRoot = target.closest('[data-mm-sort]');
    closeSortMenus(sortRoot);

    const sortToggle = target.closest('[data-mm-sort-toggle]');
    if (sortToggle) {
        toggleSortMenu(sortToggle);
        return;
    }

    const sortField = target.closest('[data-mm-sort-field]');
    if (sortField) {
        const menu = sortField.closest('[data-mm-sort-menu]');
        const field = sortField.getAttribute('data-mm-sort-field');
        const wasSelected = sortField.classList.contains('is-selected');
        const currentOrder = menu?.querySelector('.mm-sort-dir.is-active')?.getAttribute('data-mm-sort-dir') || 'asc';
        const nextOrder = wasSelected ? (currentOrder === 'asc' ? 'desc' : 'asc') : 'asc';
        setSortMenuSelection(menu, field, nextOrder);
        return;
    }

    const sortDir = target.closest('[data-mm-sort-dir]');
    if (sortDir) {
        const menu = sortDir.closest('[data-mm-sort-menu]');
        setSortMenuSelection(
            menu,
            sortDir.getAttribute('data-mm-sort-dir-field'),
            sortDir.getAttribute('data-mm-sort-dir')
        );
        return;
    }

    if (target.closest('[data-mm-sort-apply]')) {
        const menu = target.closest('[data-mm-sort-menu]');
        const field = menu?.querySelector('.mm-sort-option.is-selected')?.getAttribute('data-mm-sort-field');
        const order = menu?.querySelector('.mm-sort-dir.is-active')?.getAttribute('data-mm-sort-dir');
        viewState.sortField = field || 'name';
        viewState.sortOrder = order || 'asc';
        render();
        return;
    }

    if (target.closest('[data-mm-sort-clear]')) {
        viewState.sortField = 'name';
        viewState.sortOrder = 'asc';
        render();
        return;
    }

    const navButton = target.closest('[data-mm-tab]');
    if (navButton) {
        viewState.tab = navButton.getAttribute('data-mm-tab') || 'home';
        if (viewState.tab === 'home') viewState.query = '';
        syncSearchInput();
        render({ focusContent: true });
        return;
    }

    const selectButton = target.closest('[data-mm-select]');
    if (selectButton) {
        viewState.selectedPath = selectButton.getAttribute('data-mm-select');
        render();
        const content = contentEl();
        if (content) {
            content.scrollTo({ top: 0, behavior: 'smooth' });
        }
        const heading = content?.querySelector('.mm-hero h1');
        if (heading) heading.focus({ preventScroll: true });
        return;
    }

    if (target.closest('[data-mm-play]')) {
        playFeature();
        return;
    }

    if (target.closest('[data-mm-favorite]')) {
        toggleFavorite();
        return;
    }

    if (target.closest('[data-mm-folder]')) {
        navigateToFolder(target.closest('[data-mm-folder]').getAttribute('data-mm-folder'));
        return;
    }

    if (target.closest('[data-mm-parent]')) {
        navigateToFolder(library?.parentPath || '');
        return;
    }

    if (target.closest('[data-mm-clear-search]')) {
        viewState.query = '';
        syncSearchInput();
        searchEl()?.focus();
        render();
        return;
    }

    if (target.closest('[data-mm-retry]')) {
        loadLibrary(folderPath, { focusContent: true });
        return;
    }

    if (target.closest('#btnCloseMovieMode')) {
        closeMovieModeView();
    }
}

function handleSearchInput(event) {
    viewState.query = event.target.value || '';
    syncSearchInput();
    render();
}

function handleKeydown(event) {
    if (!active) return;
    if (document.querySelector('.modal.show')) return;

    const openSort = document.querySelector('[data-mm-sort-menu]:not(.d-none)');
    if (openSort && (event.key === 'ArrowDown' || event.key === 'ArrowUp')) {
        const items = [...openSort.querySelectorAll('[data-mm-sort-field], [data-mm-sort-clear], [data-mm-sort-apply]')];
        if (items.length) {
            event.preventDefault();
            const currentIdx = items.indexOf(document.activeElement);
            const step = event.key === 'ArrowDown' ? 1 : -1;
            const nextIdx = currentIdx === -1
                ? (step > 0 ? 0 : items.length - 1)
                : (currentIdx + step + items.length) % items.length;
            items[nextIdx].focus();
        }
        return;
    }

    if (event.key !== 'Escape') return;
    if (openSort) {
        const toggleBtn = openSort.closest('[data-mm-sort]')?.querySelector('[data-mm-sort-toggle]');
        closeSortMenus();
        toggleBtn?.focus({ preventScroll: true });
        event.preventDefault();
        return;
    }
    const search = searchEl();
    if (viewState.query) {
        viewState.query = '';
        syncSearchInput();
        search?.focus();
        render();
        event.preventDefault();
        return;
    }
    if (document.activeElement === search && search?.value) return;
    closeMovieModeView();
    event.preventDefault();
}

function bindShell() {
    if (bound) return;
    const root = rootEl();
    if (!root) return;
    bound = true;
    root.addEventListener('click', handleClick);
    contentEl()?.addEventListener('scroll', updateScrollEffects, { passive: true });
    searchEl()?.addEventListener('input', handleSearchInput);
    document.addEventListener('keydown', handleKeydown);
    window.addEventListener('resize', () => {
        if (active) updateHeaderState();
    });
    if (document.fonts && document.fonts.ready) {
        document.fonts.ready.then(() => {
            if (active) updateHeaderState();
        }).catch(() => {});
    }
}

export function shouldReopenMovieModeAfterPlayer() {
    const should = pendingPlayerReturn;
    pendingPlayerReturn = false;
    return should;
}

export async function openMovieModeView(options = {}) {
    const opts = typeof options === 'string' ? { path: options } : (options || {});
    const preserve = !!opts.preserveState;
    if (!preserve) {
        folderPath = opts.path || State.currentPath || '';
        viewState.tab = 'home';
        viewState.query = '';
        viewState.selectedPath = null;
        viewState.sortField = 'name';
        viewState.sortOrder = 'asc';
    }

    closeOtherViewers();
    const root = rootEl();
    if (!root) return;

    if (!active) {
        previousFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    }
    active = true;
    bindShell();

    syncSearchInput();
    updateHeaderState();

    root.classList.remove('d-none');
    root.setAttribute('aria-hidden', 'false');
    document.body.classList.add('movie-mode-active');
    renderLucideIcons(root);
    syncHorizontalScrollFades();

    const workspaceView = document.getElementById('workspaceView');
    const toolbar = document.getElementById('portalToolbar');
    if (workspaceView) workspaceView.classList.add('d-none');
    if (toolbar) toolbar.classList.add('d-none');

    await loadLibrary(folderPath, { focusContent: true });
}

export function closeMovieModeView(options = {}) {
    const restoreFocus = options?.restoreFocus !== false;
    const root = rootEl();
    const wasActive = active;
    active = false;
    pendingPlayerReturn = false;
    loadToken++;
    clearHorizontalScrollFades();
    if (root) {
        root.classList.add('d-none');
        root.setAttribute('aria-hidden', 'true');
        const header = root.querySelector('.mm-header');
        if (header) header.classList.remove('is-scrolled');
    }
    document.body.classList.remove('movie-mode-active');

    const workspaceView = document.getElementById('workspaceView');
    const toolbar = document.getElementById('portalToolbar');
    if (workspaceView) workspaceView.classList.remove('d-none');
    if (toolbar) toolbar.classList.remove('d-none');

    if (restoreFocus && previousFocus && document.contains(previousFocus)) {
        try { previousFocus.focus({ preventScroll: true }); } catch (_) {}
    }
    if (wasActive) {
        document.dispatchEvent(new CustomEvent('movie-mode:closed'));
    }
}
