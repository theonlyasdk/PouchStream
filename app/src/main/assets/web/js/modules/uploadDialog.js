/**
 * PouchStream Upload Dialog Module
 * Handles file and folder staging, drag-and-drop onto modal dropzone, and recursive upload progress tracking.
 */
import { State } from '../state.js?v=3';
import { UI } from '../ui.js?v=3';
import { extractDataTransferItems, uploadRecursivePayload } from './uploader.js?v=3';

export function setupUploadDialog(options = {}) {
    const { navigateTo, getUploadModalInstance } = options;

    const btnConfirmUpload = document.getElementById('btnConfirmUpload');
    const inputUploadFiles = document.getElementById('inputUploadFiles');
    const inputUploadFolder = document.getElementById('inputUploadFolder');
    const btnBrowseFiles = document.getElementById('btnBrowseFiles');
    const btnBrowseFolder = document.getElementById('btnBrowseFolder');
    const uploadDropzone = document.getElementById('uploadDropzone');
    const uploadFilesSummary = document.getElementById('uploadFilesSummary');
    const uploadProgressContainer = document.getElementById('uploadProgressContainer');
    const uploadProgressBar = document.getElementById('uploadProgressBar');
    const uploadStatusText = document.getElementById('uploadStatusText');
    const uploadPercentText = document.getElementById('uploadPercentText');

    let stagedFiles = [];
    let stagedEmptyDirs = [];

    const updateStagedFilesSummary = () => {
        if (!uploadFilesSummary) return;
        const totalItems = stagedFiles.length + stagedEmptyDirs.length;
        if (totalItems === 0) {
            uploadFilesSummary.textContent = 'No files selected';
        } else if (stagedFiles.length === 1 && stagedEmptyDirs.length === 0) {
            const name = stagedFiles[0].relativePath || stagedFiles[0].name;
            uploadFilesSummary.textContent = `${name} (${UI.formatBytes(stagedFiles[0].size)})`;
        } else {
            const totalBytes = stagedFiles.reduce((acc, f) => acc + (f.size || 0), 0);
            uploadFilesSummary.textContent = `${stagedFiles.length} file(s)${stagedEmptyDirs.length ? `, ${stagedEmptyDirs.length} folder(s)` : ''} (${UI.formatBytes(totalBytes)})`;
        }
    };

    const resetUploadForm = () => {
        stagedFiles = [];
        stagedEmptyDirs = [];
        if (inputUploadFiles) inputUploadFiles.value = '';
        if (inputUploadFolder) inputUploadFolder.value = '';
        updateStagedFilesSummary();
        if (uploadProgressContainer) uploadProgressContainer.classList.add('d-none');
        if (uploadProgressBar) {
            uploadProgressBar.style.width = '0%';
            uploadProgressBar.setAttribute('aria-valuenow', '0');
        }
        if (uploadPercentText) uploadPercentText.textContent = '0%';
        if (uploadStatusText) uploadStatusText.textContent = 'Uploading...';
        if (uploadDropzone) uploadDropzone.classList.remove('drag-active');
        if (btnConfirmUpload) btnConfirmUpload.disabled = false;
    };

    if (btnBrowseFiles && inputUploadFiles) {
        btnBrowseFiles.addEventListener('click', (e) => {
            e.stopPropagation();
            inputUploadFiles.click();
        });
    }

    if (btnBrowseFolder && inputUploadFolder) {
        btnBrowseFolder.addEventListener('click', (e) => {
            e.stopPropagation();
            inputUploadFolder.click();
        });
    }

    if (uploadDropzone) {
        uploadDropzone.addEventListener('click', (e) => {
            if (e.target && e.target.id === 'btnBrowseFolder') return;
            if (inputUploadFiles) inputUploadFiles.click();
        });

        uploadDropzone.addEventListener('dragover', (e) => {
            e.preventDefault();
            e.stopPropagation();
            uploadDropzone.classList.add('drag-active');
        });

        uploadDropzone.addEventListener('dragleave', (e) => {
            e.preventDefault();
            e.stopPropagation();
            uploadDropzone.classList.remove('drag-active');
        });

        uploadDropzone.addEventListener('drop', async (e) => {
            e.preventDefault();
            e.stopPropagation();
            uploadDropzone.classList.remove('drag-active');
            if (e.dataTransfer) {
                if (uploadFilesSummary) uploadFilesSummary.textContent = 'Scanning dropped items...';
                const res = await extractDataTransferItems(e.dataTransfer);
                stagedFiles = res.files;
                stagedEmptyDirs = res.emptyDirs;
                updateStagedFilesSummary();
            }
        });
    }

    if (inputUploadFiles) {
        inputUploadFiles.addEventListener('change', () => {
            if (inputUploadFiles.files && inputUploadFiles.files.length > 0) {
                stagedFiles = Array.from(inputUploadFiles.files);
                stagedEmptyDirs = [];
                updateStagedFilesSummary();
            }
        });
    }

    if (inputUploadFolder) {
        inputUploadFolder.addEventListener('change', () => {
            if (inputUploadFolder.files && inputUploadFolder.files.length > 0) {
                stagedFiles = Array.from(inputUploadFolder.files).map(f => {
                    const rel = f.webkitRelativePath || f.name;
                    Object.defineProperty(f, 'relativePath', { value: rel, writable: true, configurable: true });
                    return f;
                });
                stagedEmptyDirs = [];
                updateStagedFilesSummary();
            }
        });
    }

    const uploadModalEl = document.getElementById('uploadModal');
    if (uploadModalEl) {
        uploadModalEl.addEventListener('hidden.bs.modal', () => {
            resetUploadForm();
        });
    }

    if (btnConfirmUpload) {
        btnConfirmUpload.addEventListener('click', async () => {
            const files = stagedFiles.length > 0 ? stagedFiles : (inputUploadFiles ? Array.from(inputUploadFiles.files || []) : []);
            if ((!files || files.length === 0) && stagedEmptyDirs.length === 0) {
                UI.showToast('Upload Warning', 'Please select or drop files or folders to upload', 'warning');
                return;
            }

            btnConfirmUpload.disabled = true;
            if (uploadProgressContainer) uploadProgressContainer.classList.remove('d-none');
            if (uploadStatusText) uploadStatusText.textContent = `Uploading ${files.length} file(s)...`;
            if (uploadProgressBar) uploadProgressBar.style.width = '0%';
            if (uploadPercentText) uploadPercentText.textContent = '0%';

            try {
                await uploadRecursivePayload(State.currentPath, files, stagedEmptyDirs, (pct) => {
                    if (uploadProgressBar) {
                        uploadProgressBar.style.width = `${pct}%`;
                        uploadProgressBar.setAttribute('aria-valuenow', `${pct}`);
                    }
                    if (uploadPercentText) uploadPercentText.textContent = `${pct}%`;
                    if (uploadStatusText) {
                        if (pct >= 100) {
                            uploadStatusText.textContent = 'Finalizing transfer...';
                        } else {
                            uploadStatusText.textContent = `Uploading ${files.length} file(s)...`;
                        }
                    }
                });
                const modal = getUploadModalInstance ? getUploadModalInstance() : null;
                if (modal) modal.hide();
                UI.showToast('Upload Complete', `Uploaded ${files.length} file(s) successfully`, 'success');
                resetUploadForm();
                if (navigateTo) navigateTo(State.currentPath, true);
            } catch (e) {
                UI.showToast('Upload Error', e.message, 'danger');
                if (uploadStatusText) uploadStatusText.textContent = 'Upload failed';
                if (uploadProgressBar) uploadProgressBar.classList.remove('progress-bar-animated');
                if (btnConfirmUpload) btnConfirmUpload.disabled = false;
            }
        });
    }
}
