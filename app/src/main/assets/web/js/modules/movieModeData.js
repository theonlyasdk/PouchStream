/**
 * PouchStream Movie Mode data shaping.
 * Reads the active folder, joins resume progress and favorites, and builds
 * the rows used by the cinematic library view.
 */
import { Api } from '../api.js?v=3';
import { State } from '../state.js?v=3';

const VIDEO_EXTENSIONS = new Set(['mp4', 'mkv', 'webm', 'mov', 'avi', 'm4v', 'mpeg', 'mpg', 'ts']);
const LS_POSITIONS = 'player.video:seek_positions';
const HERO_THUMB_WIDTH = 1920;

export function isVideoItem(item) {
    if (!item || item.isDirectory) return false;
    const ext = String(item.extension || '').toLowerCase();
    const mime = String(item.mimeType || '').toLowerCase();
    return mime.startsWith('video/') || VIDEO_EXTENSIONS.has(ext);
}

export function movieTitle(item) {
    const name = String(item?.name || '');
    const withoutExtension = name.replace(/\.[^.]+$/, '');
    return withoutExtension.replace(/[._]+/g, ' ').replace(/\s+/g, ' ').trim() || name;
}

export function thumbnailUrl(item, width) {
    const size = Number(width) > 0 ? `&w=${Math.round(Number(width))}` : '';
    return `/api/thumbnail?path=${encodeURIComponent(item.path)}&v=${item.lastModified || 0}-${item.size || 0}${size}`;
}

export function streamUrl(item) {
    return `/api/stream?path=${encodeURIComponent(item.path)}`;
}

export function formatBytes(bytes) {
    const value = Number(bytes) || 0;
    if (value <= 0) return '0 B';
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    const index = Math.min(Math.floor(Math.log(value) / Math.log(1024)), units.length - 1);
    const size = value / Math.pow(1024, index);
    return `${size >= 10 || index === 0 ? Math.round(size) : size.toFixed(1)} ${units[index]}`;
}

export function formatDate(timestamp) {
    const time = Number(timestamp);
    if (!time) return 'Unknown date';
    try {
        return new Date(time).toLocaleDateString(undefined, {
            year: 'numeric',
            month: 'short',
            day: 'numeric'
        });
    } catch (_) {
        return 'Unknown date';
    }
}

export function formatDuration(seconds) {
    const total = Math.max(0, Math.round(Number(seconds) || 0));
    if (!total) return '';
    const hours = Math.floor(total / 3600);
    const minutes = Math.floor((total % 3600) / 60);
    const secs = total % 60;
    if (hours > 0) {
        return `${hours}:${String(minutes).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
    }
    return `${minutes}:${String(secs).padStart(2, '0')}`;
}

function readLocalPositions() {
    try {
        const raw = JSON.parse(localStorage.getItem(LS_POSITIONS) || '{}');
        return raw && typeof raw === 'object' ? raw : {};
    } catch (_) {
        return {};
    }
}

async function readServerWatchState() {
    try {
        const res = await fetch('/api/watch-state');
        if (!res.ok) return {};
        const data = await res.json();
        return data && data.entries && typeof data.entries === 'object' ? data.entries : {};
    } catch (_) {
        return {};
    }
}

function attachProgress(item, serverEntries, localPositions) {
    const entry = serverEntries[item.path] || null;
    const serverPosition = entry ? Number(entry.position || 0) / 1000 : 0;
    const localPosition = Number(localPositions[item.path]) || 0;
    const position = Math.max(serverPosition, localPosition);
    const duration = entry ? Number(entry.duration || 0) / 1000 : 0;
    const watched = !!(entry && entry.watched);
    const nearEnd = duration > 0 && position >= duration - 5;
    const progressRatio = duration > 0 ? Math.min(1, Math.max(0, position / duration)) : 0;

    return {
        ...item,
        title: movieTitle(item),
        position: position > 3 ? position : 0,
        duration,
        watched: watched || nearEnd,
        progressRatio,
        favorite: State.isFavorite(item.path),
        thumbnail: thumbnailUrl(item),
        heroThumbnail: thumbnailUrl(item, HERO_THUMB_WIDTH),
        stream: streamUrl(item)
    };
}

export async function loadMovieLibrary(path = State.currentPath) {
    const [listing, serverEntries] = await Promise.all([
        Api.getFiles(path),
        readServerWatchState()
    ]);
    const localPositions = readLocalPositions();
    const items = Array.isArray(listing.items) ? listing.items : [];
    const videos = items.filter(isVideoItem).map(item => attachProgress(item, serverEntries, localPositions));
    const folders = items.filter(item => item.isDirectory);

    const recentlyAdded = [...videos].sort((a, b) => (Number(b.lastModified) || 0) - (Number(a.lastModified) || 0));
    const allVideos = [...videos].sort((a, b) => a.title.localeCompare(b.title, undefined, { numeric: true, sensitivity: 'base' }));
    const favorites = allVideos.filter(item => item.favorite);
    const continueWatching = allVideos
        .filter(item => item.position > 0 && !item.watched)
        .sort((a, b) => b.progressRatio - a.progressRatio);

    return {
        path: listing.currentPath || path || '',
        name: listing.currentName || (path ? path.split('/').pop() : 'Library'),
        parentPath: listing.parentPath || '',
        videos: allVideos,
        folders,
        continueWatching,
        recentlyAdded,
        favorites,
        allVideos,
        feature: continueWatching[0] || recentlyAdded[0] || allVideos[0] || null,
        counts: {
            videos: videos.length,
            folders: folders.length,
            totalSize: videos.reduce((total, item) => total + (Number(item.size) || 0), 0)
        }
    };
}

export function findVideo(data, path) {
    if (!data || !path) return null;
    return data.videos.find(item => item.path === path) || null;
}
