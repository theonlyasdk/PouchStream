/**
 * PouchStream Live Statistics & Connected Clients Monitor Module
 */
import { Api } from '../api.js?v=3';
import { UI } from '../ui.js?v=3';

let statsInterval = null;

export function initStatsMonitor() {
    const btnRefresh = document.getElementById('btnRefreshStats');
    if (btnRefresh) {
        btnRefresh.addEventListener('click', () => {
            if (btnRefresh.disabled) return;
            fetchAndRenderStats(true);
        });
    }

    const blockedList = document.getElementById('statsBlockedList');
    if (blockedList) {
        blockedList.addEventListener('click', async (e) => {
            const btn = e.target.closest('[data-unblock-ip]');
            if (!btn) return;
            const ip = btn.getAttribute('data-unblock-ip');
            if (!ip) return;
            try {
                await Api.unblockIp(ip);
                UI.showToast('IP Unblocked', `${ip} can now reconnect`, 'success');
                fetchAndRenderStats();
            } catch (err) {
                console.error('Failed to unblock IP:', err);
                UI.showToast('Unblock Failed', err.message || `Could not unblock ${ip}`, 'danger');
            }
        });
    }

    const clientsList = document.getElementById('statsClientsList');
    if (clientsList) {
        clientsList.addEventListener('click', async (e) => {
            const kickBtn = e.target.closest('[data-kick-ip]');
            if (kickBtn) {
                const ip = kickBtn.getAttribute('data-kick-ip');
                if (!ip) return;
                const confirmed = await UI.confirmAction({
                    title: 'Disconnect Client',
                    message: `Disconnect ${ip}? The client is dropped now and refused for 20 seconds, but is not blocked.`,
                    confirmText: 'Kick',
                    variant: 'warning'
                });
                if (!confirmed) return;
                try {
                    const data = await Api.kickIp(ip);
                    UI.showToast('Client Kicked', `${ip} disconnected for ${data.cooldownSeconds || 20}s`, 'success');
                    // Drop the row immediately: if we kicked ourselves the follow-up fetch will 403.
                    const row = clientsList.querySelector(`.stats-client-row[data-client-ip="${ip}"]`);
                    if (row) row.remove();
                    if (!clientsList.querySelector('.stats-client-row')) {
                        clientsList.innerHTML = '<div class="stats-empty-msg"><ion-icon name="tv"></ion-icon><span>No clients connected yet. Connect from another device on this network.</span></div>';
                    }
                    fetchAndRenderStats();
                } catch (err) {
                    console.error('Failed to kick client:', err);
                    UI.showToast('Kick Failed', err.message || 'Could not disconnect client', 'danger');
                }
                return;
            }

            const btn = e.target.closest('[data-block-ip]');
            if (!btn) return;
            const ip = btn.getAttribute('data-block-ip');
            if (!ip) return;
            const confirmed = await UI.confirmAction({
                title: 'Block IP Address',
                message: `Block IP ${ip} for this session? Any active streams will be immediately rejected with 403 Forbidden.`,
                confirmText: 'Block IP',
                variant: 'danger'
            });
            if (confirmed) {
                try {
                    await Api.blockIp(ip);
                    UI.showToast('IP Blocked', `${ip} blocked for this session`, 'warning');
                    fetchAndRenderStats();
                } catch (err) {
                    console.error('Failed to block IP:', err);
                    UI.showToast('Block Failed', err.message || `Could not block ${ip}`, 'danger');
                }
            }
        });
    }

    const rowOpenStats = document.getElementById('rowOpenStatsDialog');
    if (rowOpenStats) {
        rowOpenStats.addEventListener('click', () => {
            // Bootstrap opens the modal via data-bs-* attributes.
            // Ensure polling starts even if the shown event is delayed.
            setTimeout(() => startStatsPolling(), 0);
        });
    }

    const statsModal = document.getElementById('statsModal');
    if (statsModal) {
        statsModal.addEventListener('shown.bs.modal', () => {
            startStatsPolling();
        });
        statsModal.addEventListener('hidden.bs.modal', () => {
            stopStatsPolling();
        });
    }
}

export function startStatsPolling() {
    stopStatsPolling();
    fetchAndRenderStats();
    statsInterval = setInterval(() => {
        const statsModal = document.getElementById('statsModal');
        if (statsModal && statsModal.classList.contains('show')) {
            fetchAndRenderStats();
        } else {
            stopStatsPolling();
        }
    }, 2000);
}

export function stopStatsPolling() {
    if (statsInterval) {
        clearInterval(statsInterval);
        statsInterval = null;
    }
}

export async function fetchAndRenderStats(showLoading = false) {
    const btnRefresh = document.getElementById('btnRefreshStats');
    if (showLoading && btnRefresh) {
        btnRefresh.disabled = true;
        btnRefresh.classList.add('is-loading');
        btnRefresh.setAttribute('aria-busy', 'true');
    }
    try {
        const data = await Api.getStats();
        renderStats(data);
    } catch (err) {
        console.warn('Failed to load server stats:', err);
    } finally {
        if (showLoading && btnRefresh) {
            btnRefresh.disabled = false;
            btnRefresh.classList.remove('is-loading');
            btnRefresh.removeAttribute('aria-busy');
        }
    }
}

function escapeHtml(str) {
    if (!str) return '';
    return String(str)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;');
}

function formatUptime(seconds) {
    if (seconds < 60) return seconds + 's';
    if (seconds < 3600) return `${Math.floor(seconds / 60)}m ${seconds % 60}s`;
    return `${Math.floor(seconds / 3600)}h ${Math.floor((seconds % 3600) / 60)}m`;
}

function getClientPlatform(userAgent) {
    const platforms = [
        ['Windows Phone', /windows phone/i],
        ['iOS', /iphone|ipad|ipod/i],
        ['Android', /android/i],
        ['ChromeOS', /cros/i],
        ['Smart TV', /tizen|smart-tv|webos|web0s/i],
        ['Windows', /windows/i],
        ['macOS', /macintosh|mac os/i],
        ['Linux', /linux|x11/i]
    ];
    return platforms.find(([, pattern]) => pattern.test(userAgent))?.[0] || 'Unknown';
}

function renderStats(data) {
    if (!data) return;

    // Overview table values
    const tvClients = document.getElementById('statActiveClients');
    if (tvClients) tvClients.textContent = `${data.activeClients || 0} active (${data.totalClientsSeen || 0} seen)`;

    const tvSpeed = document.getElementById('statCurrentSpeed');
    if (tvSpeed) tvSpeed.textContent = data.currentTransferRateFormatted || '0 B/s';

    const tvData = document.getElementById('statTotalData');
    if (tvData) tvData.textContent = data.totalBytesServedFormatted || '0 B';

    const tvRequests = document.getElementById('statTotalRequests');
    if (tvRequests) tvRequests.textContent = data.totalRequests || '0';

    const tvUptime = document.getElementById('statServerUptime');
    if (tvUptime && data.uptimeSeconds !== undefined) {
        tvUptime.textContent = formatUptime(data.uptimeSeconds);
    }

    // Connected clients
    const clientsContainer = document.getElementById('statsClientsList');
    if (clientsContainer) {
        const clients = data.clients || [];
        if (clients.length === 0) {
            clientsContainer.innerHTML = `<div class="stats-empty-msg"><ion-icon name="tv"></ion-icon><span>No clients connected yet. Connect from another device on this network.</span></div>`;
        } else {
            let html = '';
            for (const c of clients) {
                const isActive = c.isActive;
                const dotColor = isActive ? '#22c55e' : '#6b7280';
                const dotTitle = isActive ? 'Active' : 'Idle';
                const isBlocked = c.isBlocked;
                const fileHtml = c.currentFile && c.currentFile !== '/'
                    ? `<div class="stats-client-file">${escapeHtml(c.currentFile)}</div>`
                    : '';
                const hostPart = c.hostname && c.hostname !== c.ip ? `${escapeHtml(c.hostname)} · ` : '';
                const timeAgo = c.lastSeenAgoSeconds < 3 ? 'Active just now' : `${c.lastSeenAgoSeconds}s ago`;
                const device = escapeHtml(c.device || 'Device');
                const userAgent = c.userAgent || '';

                html += `
                    <div class="stats-client-row" data-client-ip="${escapeHtml(c.ip)}">
                        <div class="d-flex align-items-start gap-2 overflow-hidden" style="min-width: 0;">
                            <span class="stats-client-dot" style="background-color: ${dotColor};" title="${dotTitle}"></span>
                            <div style="min-width: 0;">
                                <div class="stats-client-ip">${escapeHtml(c.ip)} <span style="font-weight: 400; color: #6b7280;">· ${device}</span></div>
                                <div class="stats-client-detail">${hostPart}${timeAgo}</div>
                                <div class="stats-client-detail">Platform: ${getClientPlatform(userAgent)}</div>
                                <div class="stats-client-detail stats-client-user-agent">User agent: ${escapeHtml(userAgent || 'Unavailable')}</div>
                                ${fileHtml}
                                <div class="stats-client-transfer">Speed: ${escapeHtml(c.transferRateFormatted || '0 B/s')} · Total: ${escapeHtml(c.totalServedFormatted || '0 B')} · ${c.totalRequests || 0} req</div>
                            </div>
                        </div>
                        <div class="stats-client-actions ms-2 flex-shrink-0">
                            ${isBlocked
                                ? `<button class="stats-action-btn stats-action-btn--warning text-nowrap" data-unblock-ip="${escapeHtml(c.ip)}" type="button">Unblock</button>`
                                : `<div class="d-flex gap-2">
                                    <button class="stats-action-btn text-nowrap" data-kick-ip="${escapeHtml(c.ip)}" type="button" title="Disconnect this client for 20 seconds">Kick</button>
                                    <button class="stats-action-btn stats-action-btn--danger text-nowrap" data-block-ip="${escapeHtml(c.ip)}" type="button">Block IP</button>
                                   </div>`
                            }
                        </div>
                    </div>`;
            }
            clientsContainer.innerHTML = html;
        }
    }

    // Blocked IPs
    const blockedSection = document.getElementById('statsBlockedSection');
    const blockedContainer = document.getElementById('statsBlockedList');
    if (blockedSection && blockedContainer) {
        const blocked = data.blockedIps || [];
        if (blocked.length === 0) {
            blockedSection.classList.add('d-none');
            blockedContainer.innerHTML = '';
        } else {
            blockedSection.classList.remove('d-none');
            let html = '';
            for (const ip of blocked) {
                html += `
                    <div class="stats-blocked-row">
                        <div>
                            <span class="stats-blocked-ip">${escapeHtml(ip)}</span>
                            <span style="color: #6b7280; margin-left: 8px;">(Session blocked)</span>
                        </div>
                        <button class="stats-action-btn stats-action-btn--warning" data-unblock-ip="${escapeHtml(ip)}" type="button">Unblock</button>
                    </div>`;
            }
            blockedContainer.innerHTML = html;
        }
    }

    // Recent Requests — rendered as a proper bordered table
    const requestsContainer = document.getElementById('statsRecentRequestsList');
    if (requestsContainer) {
        const reqs = data.recentRequests || [];
        if (reqs.length === 0) {
            requestsContainer.innerHTML = `<div class="stats-empty-msg"><ion-icon name="time"></ion-icon><span>No requests recorded yet.</span></div>`;
        } else {
            const slice = reqs.slice(0, 15);
            let rows = '';
            for (const r of slice) {
                const date = new Date(r.timestamp);
                const timeStr = date.toTimeString().split(' ')[0];
                const statusClass = (r.statusCode >= 200 && r.statusCode < 400) ? 'status-ok' : 'status-err';
                rows += `
                        <tr>
                            <td class="col-method">${escapeHtml(r.method)}</td>
                            <td class="col-status ${statusClass}">${r.statusCode}</td>
                            <td class="col-path" title="${escapeHtml(r.path)}">${escapeHtml(r.path)}</td>
                            <td class="col-ip">${escapeHtml(r.ip)}</td>
                            <td class="col-size">${escapeHtml(r.bytesSentFormatted || '0 B')}</td>
                            <td class="col-time">${r.durationMs}ms</td>
                            <td class="col-clock">${timeStr}</td>
                        </tr>`;
            }
            requestsContainer.innerHTML = `
                <table class="stats-requests-table">
                    <thead>
                        <tr>
                            <th>Method</th>
                            <th>Status</th>
                            <th>Path</th>
                            <th>Client</th>
                            <th>Size</th>
                            <th>Duration</th>
                            <th>Time</th>
                        </tr>
                    </thead>
                    <tbody>${rows}</tbody>
                </table>`;
        }
    }
}
