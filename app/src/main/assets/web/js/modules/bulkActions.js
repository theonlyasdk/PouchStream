/**
 * PouchStream Bulk Operations & Actions Drawer Module
 * Handles multi-selection bar, bulk download, bulk zip, bulk delete, and bulk move.
 */
import { Api } from '../api.js?v=3';
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';

export function setupBulkActions(options = {}) {
    const { navigateTo, renderActiveTable } = options;

    const bulkBar = document.getElementById('bulkActionsBar');
    const countEl = document.getElementById('bulkSelectedCount');
    const clearHover = document.getElementById('bulkClearHover');
    const btnCount = document.getElementById('btnBulkCount');
    const btnDownload = document.getElementById('btnBulkDownload');
    const btnDelete = document.getElementById('btnBulkDelete');
    const btnMove = document.getElementById('btnBulkMove');
    const chkAll = document.getElementById('chkSelectAll');

    const updateBar = () => {
        const sel = State.selectedPaths.size;
        if (bulkBar) {
            if (sel > 0) {
                bulkBar.classList.remove('d-none');
                bulkBar.classList.add('d-flex');
                // trigger reflow then slide down
                void bulkBar.offsetHeight;
                bulkBar.classList.add('show');
            } else {
                bulkBar.classList.remove('show');
                setTimeout(() => {
                    if (State.selectedPaths.size === 0) {
                        bulkBar.classList.add('d-none');
                        bulkBar.classList.remove('d-flex');
                    }
                }, 360);
            }
        }
        if (countEl) countEl.textContent = `${sel} selected`;
        if (chkAll) {
            const all = State.getFilteredItems().map(i => i.path);
            const c = all.filter(p => State.selectedPaths.has(p)).length;
            chkAll.checked = all.length > 0 && c === all.length;
            chkAll.indeterminate = c > 0 && c < all.length;
            chkAll.style.visibility = sel > 0 ? 'visible' : 'hidden';
        }
    };

    // merged count/clear: hover shows Clear
    if (btnCount && countEl && clearHover) {
        btnCount.addEventListener('mouseenter', () => {
            countEl.classList.add('d-none');
            clearHover.classList.remove('d-none');
            clearHover.classList.add('d-flex');
        });
        btnCount.addEventListener('mouseleave', () => {
            countEl.classList.remove('d-none');
            clearHover.classList.add('d-none');
            clearHover.classList.remove('d-flex');
        });
        btnCount.addEventListener('click', () => {
            State.clearSelection();
            UI.updateSelectionUI();
            updateBar();
            if (renderActiveTable) renderActiveTable();
        });
    }

    window.addEventListener('pouch:selectionChanged', updateBar);

    // Also update after table render
    const origRender = UI.renderTable.bind(UI);
    UI.renderTable = (...args) => {
        origRender(...args);
        updateBar();
    };

    if (chkAll) {
        chkAll.addEventListener('change', () => {
            const all = State.getFilteredItems();
            if (chkAll.checked) {
                // Cascade: only animate newly selected (skip already selected) - fast 22ms stagger
                const toSelect = all.filter(i => !State.selectedPaths.has(i.path));
                if (toSelect.length === 0) {
                    UI.updateSelectionUI();
                    updateBar();
                    return;
                }
                // Prevent immediate bulk add - add with fast stagger
                toSelect.forEach((item, idx) => {
                    setTimeout(() => {
                        State.selectedPaths.add(item.path);
                        const row = document.querySelector(`#fileTableBody tr[data-path="${CSS.escape(item.path)}"]`);
                        if (row) {
                            row.classList.add('row-selected', 'row-cascade');
                            const icon = row.querySelector('.row-icon');
                            const chk = row.querySelector('.row-chk');
                            if (icon) icon.style.display = 'none';
                            if (chk) { chk.style.display = 'block'; chk.checked = true; }
                            setTimeout(() => row.classList.remove('row-cascade'), 560);
                        }
                        // live update header checkbox / bulk count without full rerender
                        const allPaths = State.getFilteredItems().map(p => p.path);
                        const c = allPaths.filter(p => State.selectedPaths.has(p)).length;
                        chkAll.checked = allPaths.length > 0 && c === allPaths.length;
                        chkAll.indeterminate = c > 0 && c < allPaths.length;
                        chkAll.style.visibility = State.selectedPaths.size > 0 ? 'visible' : 'hidden';
                        const cnt = document.getElementById('bulkSelectedCount');
                        if (cnt) cnt.textContent = `${State.selectedPaths.size} selected`;
                        window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
                        // On last item, sync bulk bar and do lightweight sync
                        if (idx === toSelect.length - 1) {
                            UI.updateSelectionUI();
                            updateBar();
                        }
                    }, idx * 22);
                });
            } else {
                State.selectedPaths.clear();
                UI.updateSelectionUI();
                updateBar();
                // also need to ensure rows lose animation class
                document.querySelectorAll('#fileTableBody tr.row-cascade').forEach(r => r.classList.remove('row-cascade'));
                if (renderActiveTable) renderActiveTable();
            }
        });
    }

    const btnBulkZip = document.getElementById('btnBulkZip');
    if (btnBulkZip) {
        btnBulkZip.addEventListener('click', () => {
            const sel = [...State.selectedPaths];
            if (sel.length === 0) return;
            const pathsParam = sel.join(',');
            const a = document.createElement('a');
            a.href = `/api/zip?paths=${encodeURIComponent(pathsParam)}`;
            a.download = 'selected_files.zip';
            document.body.appendChild(a);
            a.click();
            a.remove();
            UI.showToast('Download ZIP', `Started ZIP download of ${sel.length} items`, 'success');
        });
    }

    if (btnDownload) {
        btnDownload.addEventListener('click', async () => {
            const sel = [...State.selectedPaths];
            if (sel.length === 0) return;
            if (sel.length === 1) {
                const a = document.createElement('a');
                a.href = `/api/stream?path=${encodeURIComponent(sel[0])}&download=true`;
                a.download = sel[0].split('/').pop();
                document.body.appendChild(a);
                a.click();
                a.remove();
                UI.showToast('Download', 'Started download', 'success');
            } else {
                const pathsParam = sel.join(',');
                const a = document.createElement('a');
                a.href = `/api/zip?paths=${encodeURIComponent(pathsParam)}`;
                a.download = 'selected_files.zip';
                document.body.appendChild(a);
                a.click();
                a.remove();
                UI.showToast('Bulk Download', `Downloading ${sel.length} files as ZIP archive...`, 'success');
            }
        });
    }

    if (btnDelete) {
        btnDelete.addEventListener('click', async () => {
            const sel = [...State.selectedPaths];
            if (sel.length === 0) return;
            if (!confirm(`Delete ${sel.length} item(s)? This cannot be undone.`)) return;
            let ok = 0, fail = 0;
            for (const p of sel) {
                try {
                    await Api.deleteItem(p);
                    ok++;
                } catch {
                    fail++;
                }
            }
            UI.showToast('Bulk Delete', `${ok} deleted${fail ? `, ${fail} failed` : ''}`, fail ? 'danger' : 'success');
            State.clearSelection();
            window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
            if (navigateTo) navigateTo(State.currentPath, true);
        });
    }

    if (btnMove) {
        btnMove.addEventListener('click', async () => {
            const sel = [...State.selectedPaths];
            if (sel.length === 0) return;
            const dest = prompt(`Move ${sel.length} item(s) to folder (relative path, empty = root):`, State.currentPath || '');
            if (dest === null) return;
            const target = (dest || '').trim().replace(/^\/+|\/+$/g, '');
            let ok = 0, fail = 0;
            for (const p of sel) {
                const name = p.split('/').pop();
                const newPath = target ? `${target}/${name}` : name;
                try {
                    if (p === newPath) {
                        ok++;
                        continue;
                    }
                    await Api.renameItem(p, name);
                    if (target !== State.currentPath) {
                        UI.showToast('Move', 'Cross-folder move not yet supported on server — file renamed in place', 'warning');
                    }
                    ok++;
                } catch {
                    fail++;
                }
            }
            UI.showToast('Bulk Move', `${ok} moved${fail ? `, ${fail} failed` : ''}`, fail ? 'danger' : 'success');
            if (navigateTo) navigateTo(State.currentPath, true);
        });
    }
}

export function setupKeyboardHelp() {
    const overlay = document.getElementById('keyboardHelpOverlay');
    const btnClose = document.getElementById('btnCloseHelp');
    const toggle = (show) => {
        if (!overlay) return;
        if (show) {
            overlay.classList.remove('d-none');
            overlay.classList.add('d-flex');
        } else {
            overlay.classList.add('d-none');
            overlay.classList.remove('d-flex');
        }
    };

    window.addEventListener('keydown', (e) => {
        if (e.key === '?' || (e.shiftKey && e.key === '/')) {
            const ae = document.activeElement;
            if (ae && ['INPUT', 'TEXTAREA', 'SELECT'].includes(ae.tagName)) return;
            e.preventDefault();
            const isVisible = overlay && !overlay.classList.contains('d-none');
            toggle(!isVisible);
        } else if (e.key === 'Escape' && overlay && !overlay.classList.contains('d-none')) {
            toggle(false);
        }
    });

    if (btnClose) btnClose.addEventListener('click', () => toggle(false));
    if (overlay) overlay.addEventListener('click', (e) => {
        if (e.target === overlay) toggle(false);
    });
}
