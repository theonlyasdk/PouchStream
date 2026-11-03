# Frontend Audit
Scope: Bundled web application in assets (HTML/JS/CSS), Python development server harness (`tools/dev_server.py`), and Android UI activities (limited coverage: MainActivity, SettingsActivity).
Date: 2026-11-02

| Severity | Count |
| :--- | :--- |
| Critical | 1 |
| High | 3 |
| Medium | 4 |
| Low | 1 |

---

## Critical

### F-001: Unvirtualized Full DOM Re-render on Table Updates
- **Severity**: Critical
- **Category**: Performance / Bug
- **File**: `app/src/main/assets/web/js/ui.js:233`, `290-547`, `app/src/main/assets/web/js/app.js:330-341`
- **Description**: `renderTable` clears the entire table body via `tbody.innerHTML = ''` and creates individual table row elements with full event listeners for all items on every navigation, filter change, sort, or poll event. In folders with thousands of items, this locks the main UI thread, causes substantial rendering jank, and spikes browser memory usage.
- **Evidence**:
```javascript
        const items = State.getFilteredItems();
        tbody.innerHTML = '';
        if (this._thumbObserver) {
            this._thumbObserver.disconnect();
            this._thumbObserver = null;
        }
...
        items.forEach(item => {
            const tr = document.createElement('tr');
```
- **Suggested Fix**: Use DOM virtualization (windowing) or paging to render only visible rows, and diff existing rows rather than tearing down and reconstructing the entire table on each refresh.

---

## High

### F-002: Monolithic Upload Lacking Chunking, Pause, or Cancellation
- **Severity**: High
- **Category**: Bug / Resilience
- **File**: `app/src/main/assets/web/js/api.js:120-156`, `app/src/main/assets/web/js/modules/uploader.js:80-149`
- **Description**: `uploadFiles` bundles all selected files into a single `FormData` payload submitted over one `XMLHttpRequest` without chunking, pause/resume capability, or abort handles. A momentary Wi-Fi disruption or large file failure cancels the entire batch with no recovery mechanism.
- **Evidence**:
```javascript
    uploadFiles(path, fileList, onProgress) {
        return new Promise((resolve, reject) => {
            const formData = new FormData();
            formData.append('path', path);
            for (let i = 0; i < fileList.length; i++) {
                const file = fileList[i];
                const relPath = file.relativePath || file.webkitRelativePath || file.name;
                formData.append(`file_${i}`, file, relPath);
            }
```
- **Suggested Fix**: Upload files individually or in manageable chunks with explicit `AbortController` / `xhr.abort()` support, displaying per-file progress and allowing retries for failed transfers.

### F-003: Misleading Bulk Move Operation Renames Files in Place
- **Severity**: High
- **Category**: Bug
- **File**: `app/src/main/assets/web/js/modules/bulkActions.js:192-220`
- **Description**: The Bulk Move action prompts for a destination directory but delegates directly to `Api.renameItem(p, name)`. Because cross-folder moves are not supported by the backend, the items remain in their existing folder while the UI displays a toast claiming the move succeeded.
- **Evidence**:
```javascript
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
```
- **Suggested Fix**: Hide or disable the Bulk Move action button until an endpoint for moving files is provided by the backend, or explicitly reject cross-folder attempts without indicating success.

### F-004: Destructive Controls Visible and Clickable in Read-Only Mode
- **Severity**: High
- **Category**: Bug / Security
- **File**: `app/src/main/assets/web/js/ui.js:342-386`, `app/src/main/assets/web/js/modules/fileOperations.js:40-100`
- **Description**: The web interface does not inspect the server's read-only configuration status. Actions including file deletion, renaming, directory creation, file uploading, and text editing remain exposed in the UI, resulting in unexpected 403 Forbidden errors when triggered by users.
- **Evidence**:
```javascript
                        <button type="button" class="table-action-btn" title="Rename" data-action="rename">
                            <ion-icon name="pencil"></ion-icon>
                        </button>
                        <button type="button" class="table-action-btn table-action-btn-danger" title="Delete" data-action="delete">
                            <ion-icon name="trash"></ion-icon>
                        </button>
```
- **Suggested Fix**: Check the `readOnly` flag in `/api/info`, store it in `State`, and hide or disable mutating UI buttons and drag-and-drop zones when read-only mode is active.

---

## Medium

### F-005: Monaco Editor Assets Loaded Eagerly at Page Startup
- **Severity**: Medium
- **Category**: Performance
- **File**: `app/src/main/assets/web/js/editor.js:273-276`
- **Description**: `Editor.init()` invokes `this.ensureMonaco()` immediately upon page load. This preloads Monaco editor scripts, stylesheets, and web workers over the network even when the user is only browsing directories or streaming video, wasting bandwidth and delaying initial responsiveness.
- **Evidence**:
```javascript
        // Preload Monaco in background
        this.ensureMonaco().catch(e => {
            console.warn('Monaco preloading deferred:', e.message);
        });
    },
```
- **Suggested Fix**: Load Monaco scripts on demand when the user first triggers `Editor.open()` on an editable file.

### F-006: Leaked Global Keydown Listeners in Image Viewer
- **Severity**: Medium
- **Category**: Resource Leak
- **File**: `app/src/main/assets/web/js/imageViewer.js:193-246`
- **Description**: `ImageViewer.setupHotkeys()` registers a global `window.addEventListener('keydown', ...)` handler that is never removed. Hotkey listeners remain permanently active in the browser environment across all subsequent navigation views.
- **Evidence**:
```javascript
    setupHotkeys() {
        window.addEventListener('keydown', (e) => {
            const imageView = document.getElementById('contentImageView');
            if (!imageView || imageView.classList.contains('d-none')) return;

            // Ignore when typing in inputs/textareas
            if (['INPUT', 'TEXTAREA', 'SELECT'].includes(document.activeElement?.tagName)) return;
```
- **Suggested Fix**: Attach the keydown listener when opening the image viewer and remove it via `window.removeEventListener()` in `ImageViewer.close()`.

### F-007: Incomplete Dev Server CORS Methods Diverges from Android Server
- **Severity**: Medium
- **Category**: Dev Server Parity / Bug
- **File**: `tools/dev_server.py:261-265`
- **Description**: `dev_server.py` restricts CORS headers to `GET, POST, OPTIONS`, whereas `PouchServer.java` allows `GET, POST, OPTIONS, PUT, DELETE`. REST requests using `PUT` or `DELETE` fail during CORS preflight when developing against the desktop test harness.
- **Evidence**:
```python
    def send_cors_headers(self):
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "*")
```
- **Suggested Fix**: Update `dev_server.py` to allow `"GET, POST, OPTIONS, PUT, DELETE"` matching `PouchServer.java`.

### F-008: Dev Server Polling Signature Discrepancy
- **Severity**: Medium
- **Category**: Dev Server Parity / Bug
- **File**: `tools/dev_server.py:522` vs `app/src/main/java/com/asdk/media/pouchstream/StorageHelper.java:245-247`
- **Description**: The signature calculation algorithm in `dev_server.py` omits the entry count multiplier (`len(entries) * 31`) present in Android's `StorageHelper.getDirectorySignature()`. The divergence masks polling and change-detection bugs during frontend development.
- **Evidence**:
```python
                    sig = (sig ^ int(stat.st_mtime * 1000)) + size
                    rel_item_path = os.path.relpath(entry.path, self.server.shared_dir).replace("\\", "/")
```
- **Suggested Fix**: Initialize `sig = len(entries) * 31` in `dev_server.py` prior to the loop to align the signature algorithm with the Android backend.

---

## Low

### F-009: Missing Dev Server Authentication and Read-Only Simulation
- **Severity**: Low
- **Category**: Dev Server Parity
- **File**: `tools/dev_server.py:271-275`
- **Description**: `tools/dev_server.py` provides no mechanism to simulate HTTP Basic Authentication or global read-only mode. Frontend behaviors responding to 401 Unauthorized or 403 Forbidden errors cannot be tested against the dev server.
- **Evidence**:
```python
    def do_GET(self):
        if self.reject_if_kicked():
            return
        parsed = urlparse(self.path)
        path = parsed.path
```
- **Suggested Fix**: Introduce `--auth <user:pass>` and `--read-only` command-line flags to `dev_server.py` to reproduce backend constraints locally.

---

## Not Verified

- **Subtitle Blob URL Deallocation**: The `SubtitlesManager` module manages dynamically created blob URLs for converted subtitle files. Verifying whether blob URLs are cleanly revoked across rapid media playlist changes requires memory profiling in a live browser session.

---

## Areas Reviewed

- `app/src/main/assets/web/index.html` (DOM structure, modal definitions, action controls)
- `app/src/main/assets/web/js/app.js` (Orchestration, routing, polling, directory navigation)
- `app/src/main/assets/web/js/api.js` (HTTP client, API calls, file upload via XHR)
- `app/src/main/assets/web/js/ui.js` (Table rendering, icons, formatting, thumbnail observer)
- `app/src/main/assets/web/js/state.js` (Application state, filter/sort state, favorites)
- `app/src/main/assets/web/js/player.js` (Video streaming, playback controls, subtitle attachment)
- `app/src/main/assets/web/js/editor.js` (Monaco editor loading, file reading and writing)
- `app/src/main/assets/web/js/imageViewer.js` (Image modal, zoom/pan transformations, hotkeys)
- `app/src/main/assets/web/js/modules/uploader.js` (File queue and upload dispatch)
- `app/src/main/assets/web/js/modules/uploadDialog.js` (Staging dialog UI)
- `app/src/main/assets/web/js/modules/fileOperations.js` (Rename, delete, new folder/file handlers)
- `app/src/main/assets/web/js/modules/bulkActions.js` (Multi-selection operations, bulk delete, bulk move)
- `tools/dev_server.py` (Desktop Python harness, CORS, thumbnail generator, signature logic)
- `app/src/main/java/com/asdk/media/pouchstream/MainActivity.java` (Android UI launcher and status display)
- `app/src/main/java/com/asdk/media/pouchstream/SettingsActivity.java` (Android settings screen and preferences)
