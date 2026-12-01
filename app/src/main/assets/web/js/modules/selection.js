/**
 * Workspace Marquee Drag Selection & Keyboard Shortcuts Navigation
 */
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';
import { AudioPlayer } from '../audioPlayer.js?v=3';

let activeRenameDismiss = null;

export function setActiveRenameDismiss(fn) {
    activeRenameDismiss = fn;
}

export function getActiveRenameDismiss() {
    return activeRenameDismiss;
}

export function setupDragSelection() {
    const workspace = document.getElementById('workspaceView');
    const marquee = document.getElementById('selectionMarquee');
    if (!workspace || !marquee) return;

    let isDragging = false;
    let startY = 0;
    let initialSelectedPaths = new Set();
    let isCtrlPressed = false;
    let isShiftPressed = false;

    workspace.addEventListener('mousedown', (e) => {
        // Only trigger on primary (left) button click
        if (e.button !== 0) return;
        if (e.target.closest('.file-empty-state')) return;

        // Rigid mode: ignore any row-click selection; only icon/checkbox changes selection
        // Don't trigger marquee when clicking buttons, inputs, links, or action groups / icon cells
        if (e.target.closest('button, a, input, select, textarea, .table-action-group, .portal-context-menu, [data-icon-cell]')) {
            return;
        }

        const clickedRow = e.target.closest('#fileTableBody tr[data-path]');
        isCtrlPressed = false; // rigid: ignore ctrl/shift on row click
        isShiftPressed = false;

        // If clicking empty area, clear previous selection
        if (!clickedRow) {
            if (State.selectedPaths.size > 0) {
                State.clearSelection();
                UI.updateSelectionUI();
                window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
            }
        }
        // Rigid: do NOT change selection when clicking a row - only checkbox does


        const wsRect = workspace.getBoundingClientRect();
        isDragging = true;
        // Calculate relative startY inside workspace taking scroll into account
        startY = (e.clientY - wsRect.top) + workspace.scrollTop;
        initialSelectedPaths = new Set(State.selectedPaths);

        marquee.style.top = `${startY}px`;
        marquee.style.height = '0px';
    });

    window.addEventListener('mousemove', (e) => {
        if (!isDragging) return;

        const wsRect = workspace.getBoundingClientRect();
        const currentY = (e.clientY - wsRect.top) + workspace.scrollTop;
        const diffY = Math.abs(currentY - startY);

        // Initiate marquee visibility once dragged past small threshold (4px)
        if (diffY > 4) {
            marquee.classList.remove('d-none');
            const top = Math.max(0, Math.min(startY, currentY));
            const height = diffY;

            marquee.style.top = `${top}px`;
            marquee.style.height = `${height}px`;

            // Calculate vertical bounds within viewport
            const marqueeClientTop = Math.min(
                wsRect.top + (startY - workspace.scrollTop),
                wsRect.top + (currentY - workspace.scrollTop)
            );
            const marqueeClientBottom = marqueeClientTop + height;

            // Find rows intersecting the vertical range
            const rows = document.querySelectorAll('#fileTableBody tr[data-path]');
            const newlySelected = new Set(isCtrlPressed ? initialSelectedPaths : []);

            rows.forEach(row => {
                const rect = row.getBoundingClientRect();
                const path = row.getAttribute('data-path');
                if (!path) return;

                // Vertical intersection test
                const intersects = !(rect.bottom < marqueeClientTop || rect.top > marqueeClientBottom);
                if (intersects) {
                    if (isCtrlPressed && initialSelectedPaths.has(path)) {
                        newlySelected.delete(path);
                    } else {
                        newlySelected.add(path);
                    }
                }
            });

            State.selectedPaths = newlySelected;
            UI.updateSelectionUI();
        }
    });

    const finishDrag = () => {
        if (!isDragging) return;
        isDragging = false;
        marquee.classList.add('d-none');
        marquee.style.height = '0px';
        window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
    };

    window.addEventListener('mouseup', finishDrag);
    window.addEventListener('mouseleave', finishDrag);

    // Rigid: click anywhere outside fileTableBody / bulk bar / context menu clears selection
    document.addEventListener('mousedown', (e) => {
        if (State.selectedPaths.size === 0) return;
        // Ignore clicks inside table, bulk bar, header checkbox, context menu, or icon cell
        if (e.target.closest('#fileTableBody, #bulkActionsBar, #chkSelectAll, .portal-context-menu, .file-empty-state, [data-icon-cell]')) {
            return;
        }
        // Ignore clicks on toolbar / search while still strict: clicking workspace empty already handled, this covers sidebar/topbar/outside
        // Any click truly outside the table clears
        if (e.button !== 0) return;
        State.clearSelection();
        UI.updateSelectionUI();
        window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
    });
}

export function setupKeyboardNavigation(options = {}) {
    const { promptRename } = options;
    window.addEventListener('keydown', (e) => {
        const activeRename = activeRenameDismiss || document.querySelector('.inline-rename-input');
        if (activeRename) {
            const renameInput = document.querySelector('.inline-rename-input');
            if (e.key === 'Escape' || e.key === 'Esc' || e.code === 'Escape' || e.keyCode === 27) {
                e.preventDefault();
                e.stopPropagation();
                if (activeRenameDismiss) {
                    activeRenameDismiss();
                } else if (renameInput) {
                    renameInput.dispatchEvent(new CustomEvent('restore-rename'));
                }
                return;
            }
            if (e.key === 'Enter' || e.code === 'Enter' || e.keyCode === 13) {
                e.preventDefault();
                e.stopPropagation();
                if (renameInput) {
                    renameInput.dispatchEvent(new CustomEvent('commit-rename'));
                }
                return;
            }
            // While renaming, do not move table selection
            return;
        }

        // Do not intercept if typing in inputs/textareas or modals are open or video/editor/settings views are active
        const activeEl = document.activeElement;
        if (activeEl && (activeEl.tagName === 'INPUT' || activeEl.tagName === 'TEXTAREA' || activeEl.tagName === 'SELECT' || activeEl.isContentEditable)) {
            return;
        }

        const workspaceView = document.getElementById('workspaceView');
        if (!workspaceView || workspaceView.classList.contains('d-none')) {
            return;
        }

        const anyModal = document.querySelector('.modal.show');
        if (anyModal) return;

        const rows = Array.from(document.querySelectorAll('#fileTableBody tr[data-path], #fileTableBody tr.cursor-pointer'));
        if (!rows || rows.length === 0) return;

        if (e.shiftKey && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')) {
            if (AudioPlayer.currentPath) {
                e.preventDefault();
                if (e.key === 'ArrowLeft') AudioPlayer.playPrevious();
                else AudioPlayer.playNext();
                return;
            }
        }

        const isUp = e.key === 'ArrowUp';
        const isDown = e.key === 'ArrowDown';
        const isEnter = e.key === 'Enter';
        const isEscape = e.key === 'Escape';
        const isF2 = e.key === 'F2';

        if (!isUp && !isDown && !isEnter && !isEscape && !isF2) return;

        // Find current selected index
        let currentIndex = -1;
        for (let i = 0; i < rows.length; i++) {
            const p = rows[i].getAttribute('data-path');
            if (p && State.selectedPaths.has(p)) {
                currentIndex = i;
                break;
            }
            if (rows[i].classList.contains('row-selected')) {
                currentIndex = i;
                break;
            }
        }

        if (isF2) {
            if (currentIndex >= 0 && currentIndex < rows.length) {
                const targetRow = rows[currentIndex];
                const targetPath = targetRow.getAttribute('data-path');
                if (targetPath) {
                    const item = State.items.find(it => it.path === targetPath);
                    const name = item ? item.name : (targetRow.querySelector('.file-name-label')?.textContent?.trim() || '');
                    if (name) {
                        e.preventDefault();
                        promptRename(targetPath, name);
                    }
                }
            }
            return;
        }

        if (isEscape) {
            e.preventDefault();
            State.selectedPaths.clear();
            rows.forEach(r => r.classList.remove('row-selected'));
            UI.updateSelectionUI();
            window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
            return;
        }

        if (isEnter) {
            if (currentIndex >= 0 && currentIndex < rows.length) {
                e.preventDefault();
                rows[currentIndex].dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true }));
            }
            return;
        }

        if (isDown) {
            e.preventDefault();
            let nextIndex = currentIndex + 1;
            if (nextIndex >= rows.length) nextIndex = 0;
            const targetRow = rows[nextIndex];
            const targetPath = targetRow.getAttribute('data-path');

            State.selectedPaths.clear();
            rows.forEach(r => r.classList.remove('row-selected'));

            if (targetPath) {
                State.selectedPaths.add(targetPath);
                targetRow.classList.add('row-selected');
            } else {
                targetRow.classList.add('row-selected');
            }
            UI.updateSelectionUI();
            window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
            const reducedMotion = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
            targetRow.scrollIntoView({ block: 'nearest', behavior: reducedMotion ? 'auto' : 'smooth' });
        } else if (isUp) {
            e.preventDefault();
            let prevIndex = currentIndex - 1;
            if (prevIndex < 0) prevIndex = rows.length - 1;
            const targetRow = rows[prevIndex];
            const targetPath = targetRow.getAttribute('data-path');

            State.selectedPaths.clear();
            rows.forEach(r => r.classList.remove('row-selected'));

            if (targetPath) {
                State.selectedPaths.add(targetPath);
                targetRow.classList.add('row-selected');
            } else {
                targetRow.classList.add('row-selected');
            }
            UI.updateSelectionUI();
            window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
            const reducedMotion = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
            targetRow.scrollIntoView({ block: 'nearest', behavior: reducedMotion ? 'auto' : 'smooth' });
        }
    });
}

