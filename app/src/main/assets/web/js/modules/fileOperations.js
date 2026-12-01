import { Api } from '../api.js?v=3';
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';
import { setActiveRenameDismiss, getActiveRenameDismiss } from './selection.js?v=3';

let _context = {};
let pendingRenamePath = null;
let pendingDeletePath = null;
let activeRenameDismiss = null;
setActiveRenameDismiss(null);

export function initFileOperations(ctx = {}) {
    _context = ctx;

    const btnConfirmRename = document.getElementById('btnConfirmRename');
    const inputRename = document.getElementById('inputRename');
    const renameModalEl = document.getElementById('renameModal');
    if (btnConfirmRename && inputRename && !btnConfirmRename.dataset.init) {
        btnConfirmRename.dataset.init = 'true';
        if (renameModalEl) {
            renameModalEl.addEventListener('shown.bs.modal', () => {
                inputRename.focus();
                const dotIndex = inputRename.value.lastIndexOf('.');
                if (dotIndex > 0) {
                    inputRename.setSelectionRange(0, dotIndex);
                } else {
                    inputRename.select();
                }
            });
        }
        inputRename.addEventListener('keydown', (e) => {
            if (e.key === 'Enter') {
                e.preventDefault();
                btnConfirmRename.click();
            }
        });
        btnConfirmRename.addEventListener('click', async () => {
            if (btnConfirmRename.disabled) return;
            const newName = inputRename.value.trim();
            if (!newName || !pendingRenamePath) return;

            let newPath = newName;
            if (pendingRenamePath.includes('/')) {
                const lastSlash = pendingRenamePath.lastIndexOf('/');
                newPath = pendingRenamePath.substring(0, lastSlash + 1) + newName;
            } else if (State.currentPath) {
                newPath = `${State.currentPath}/${newName}`;
            }

            btnConfirmRename.disabled = true;
            try {
                await Api.renameItem(pendingRenamePath, newName);
                if (_context.renameModalInstance) _context.renameModalInstance.hide();
                State.selectedPaths.delete(pendingRenamePath);
                State.selectedPaths.add(newPath);
                pendingRenamePath = null;
                UI.showToast('Rename Complete', `Item renamed to "${newName}"`, 'success');
                if (_context.navigateTo) _context.navigateTo(State.currentPath, true);
            } catch (e) {
                UI.showToast('Rename Failed', e.message, 'danger');
            } finally {
                btnConfirmRename.disabled = false;
            }
        });
    }

    const btnConfirmDelete = document.getElementById('btnConfirmDelete');
    if (btnConfirmDelete && !btnConfirmDelete.dataset.init) {
        btnConfirmDelete.dataset.init = 'true';
        btnConfirmDelete.addEventListener('click', async () => {
            if (btnConfirmDelete.disabled || !pendingDeletePath) return;
            const deletedPath = pendingDeletePath;
            btnConfirmDelete.disabled = true;
            try {
                await Api.deleteItem(deletedPath);
                if (_context.deleteModalInstance) _context.deleteModalInstance.hide();
                State.selectedPaths.delete(deletedPath);
                pendingDeletePath = null;
                UI.showToast('Delete Complete', 'Item was permanently removed', 'success');
                window.dispatchEvent(new CustomEvent('pouch:selectionChanged'));
                if (_context.navigateTo) _context.navigateTo(State.currentPath, true);
            } catch (e) {
                UI.showToast('Delete Failed', e.message, 'danger');
            } finally {
                btnConfirmDelete.disabled = false;
            }
        });
    }
}
/**
 * In-place Item Renaming with Inline Input & Shimmering Animation
 */

export function promptRename(path, currentName) {
    if (activeRenameDismiss) {
        activeRenameDismiss();
        activeRenameDismiss = null; setActiveRenameDismiss(null);
    }
    // Clean up any other leftover inline rename inputs in the table DOM
    document.querySelectorAll('.inline-rename-input').forEach(el => {
        const parentCell = el.closest('[data-name-cell]');
        const label = parentCell ? parentCell.querySelector('.file-name-label') : null;
        if (label) label.classList.remove('d-none');
        if (el.parentNode) el.parentNode.removeChild(el);
    });

    const row = document.querySelector(`#fileTableBody tr[data-path="${CSS.escape(path)}"]`);
    const nameCell = row ? row.querySelector('[data-name-cell]') : null;

    if (nameCell) {
        const originalSpan = nameCell.querySelector('.file-name-label');
        if (nameCell.querySelector('.inline-rename-input')) {
            return; // Already in inline rename mode
        }

        const input = document.createElement('input');
        input.type = 'text';
        input.className = 'inline-rename-input';
        input.value = currentName;

        let committed = false;
        let isRestoring = false;

        const restoreOriginal = () => {
            if (isRestoring || committed) return;
            isRestoring = true;
            if (activeRenameDismiss === restoreOriginal) {
                activeRenameDismiss = null; setActiveRenameDismiss(null);
            }
            document.removeEventListener('pointerdown', handleOutsideClick, true);
            input.classList.add('dismissing');
            setTimeout(() => {
                if (originalSpan) originalSpan.classList.remove('d-none');
                if (input.parentNode) {
                    input.parentNode.removeChild(input);
                }
            }, 120);
        };

        activeRenameDismiss = restoreOriginal; setActiveRenameDismiss(restoreOriginal);

        const commitRename = async () => {
            if (committed || isRestoring) return;
            const newName = input.value.trim();

            if (!newName || newName === currentName) {
                restoreOriginal();
                return;
            }

            committed = true;
            if (activeRenameDismiss === restoreOriginal) {
                activeRenameDismiss = null; setActiveRenameDismiss(null);
            }
            document.removeEventListener('pointerdown', handleOutsideClick, true);

            // Immediately animate outline dismissal and keep text seamlessly visible with AI chatbot shimmer
            input.classList.add('dismissing');
            if (originalSpan) {
                originalSpan.textContent = newName;
                originalSpan.classList.add('shimmering');
                originalSpan.classList.remove('d-none');
            }

            let newPath = newName;
            if (path.includes('/')) {
                const lastSlash = path.lastIndexOf('/');
                newPath = path.substring(0, lastSlash + 1) + newName;
            } else if (State.currentPath) {
                newPath = `${State.currentPath}/${newName}`;
            }

            State.selectedPaths.delete(path);
            State.selectedPaths.add(newPath);

            setTimeout(() => {
                if (input.parentNode) {
                    input.parentNode.removeChild(input);
                }
            }, 120);

            try {
                await Api.renameItem(path, newName);
                if (originalSpan) {
                    originalSpan.classList.remove('shimmering');
                }
                UI.showToast('Rename Complete', `Item renamed to "${newName}"`, 'success');
                (_context.navigateTo && _context.navigateTo(State.currentPath, true));
            } catch (e) {
                if (originalSpan) {
                    originalSpan.classList.remove('shimmering');
                    originalSpan.textContent = currentName;
                    originalSpan.classList.remove('d-none');
                }
                State.selectedPaths.delete(newPath);
                State.selectedPaths.add(path);
                UI.showToast('Rename Failed', e.message, 'danger');
            }
        };

        const handleOutsideClick = (e) => {
            if (!input.contains(e.target)) {
                restoreOriginal();
            }
        };

        input.addEventListener('commit-rename', () => commitRename());
        input.addEventListener('restore-rename', () => restoreOriginal());

        if (originalSpan) {
            input.style.fontWeight = window.getComputedStyle(originalSpan).fontWeight || '600';
            originalSpan.classList.add('d-none');
        }
        nameCell.appendChild(input);
        input.focus();

        // Select file name without extension if present
        const dotIndex = currentName.lastIndexOf('.');
        if (dotIndex > 0) {
            input.setSelectionRange(0, dotIndex);
        } else {
            input.select();
        }

        input.addEventListener('click', (e) => e.stopPropagation());
        input.addEventListener('dblclick', (e) => e.stopPropagation());
        input.addEventListener('mousedown', (e) => e.stopPropagation());

        let lastRenameArrowTime = 0;
        let lastRenameArrowKey = null;

        input.addEventListener('keydown', (e) => {
            if (e.key === 'Enter' || e.code === 'Enter' || e.keyCode === 13) {
                e.preventDefault();
                e.stopPropagation();
                commitRename();
            } else if (e.key === 'Escape' || e.key === 'Esc' || e.code === 'Escape' || e.keyCode === 27) {
                e.preventDefault();
                e.stopPropagation();
                restoreOriginal();
            } else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
                const now = Date.now();
                if (!e.repeat && lastRenameArrowKey === e.key && (now - lastRenameArrowTime) < 380) {
                    e.preventDefault();
                    e.stopPropagation();
                    const allRows = Array.from(document.querySelectorAll('#fileTableBody tr[data-path]'));
                    const curRowIdx = allRows.indexOf(row);
                    if (curRowIdx >= 0) {
                        let targetIdx = e.key === 'ArrowDown' ? curRowIdx + 1 : curRowIdx - 1;
                        if (targetIdx >= allRows.length) targetIdx = 0;
                        if (targetIdx < 0) targetIdx = allRows.length - 1;
                        const nextRow = allRows[targetIdx];
                        const nextPath = nextRow.getAttribute('data-path');
                        if (nextPath) {
                            const nextItem = State.items.find(it => it.path === nextPath);
                            const nextName = nextItem ? nextItem.name : (nextRow.querySelector('.file-name-label')?.textContent?.trim() || '');
                            restoreOriginal();
                            if (nextName) {
                                promptRename(nextPath, nextName);
                            }
                            return;
                        }
                    }
                }
                lastRenameArrowTime = now;
                lastRenameArrowKey = e.key;
            }
        });

        // Dismiss on blur (outside click / tab out)
        input.addEventListener('blur', () => {
            setTimeout(() => {
                if (!committed && !isRestoring) {
                    restoreOriginal();
                }
            }, 80);
        });

        setTimeout(() => {
            document.addEventListener('pointerdown', handleOutsideClick, true);
        }, 10);
    } else {
        // Fallback to modal rename if row is not in DOM
        pendingRenamePath = path;
        const input = document.getElementById('inputRename');
        if (input) {
            input.value = currentName;
        }
        if (_context.renameModalInstance) {
            _context.renameModalInstance.show();
        }
    }
}

export function promptDelete(path, name) {
    pendingDeletePath = path;
    const nameEl = document.getElementById('deleteItemName');
    if (nameEl) {
        nameEl.textContent = name;
    }
    if (_context.deleteModalInstance) {
        _context.deleteModalInstance.show();
    }
}

