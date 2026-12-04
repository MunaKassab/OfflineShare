let currentUpload = null;
let cancelRequested = false;
let uploadInProgress = false;
let loadingFiles = false;
let connecting = false;

function api(url, options = {}) {
    return fetch(url, {
        ...options,
        credentials: "same-origin"
    });
}

async function fetchWithTimeout(url, options = {}, timeoutMs = 8000) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);

    try {
        return await fetch(url, {
            ...options,
            credentials: "same-origin",
            signal: controller.signal
        });
    } finally {
        clearTimeout(timer);
    }
}

async function connectToMobile() {
    if (connecting) return;

    connecting = true;

    const list = document.getElementById("fileList");
    const button = document.getElementById("connectButton");

    if (button) button.disabled = true;

    const deadline = Date.now() + 120000;

    list.textContent = "Requesting permission from phone...";

    try {
        const request = await fetchWithTimeout("/auth/request");

        if (!request.ok) throw new Error("Request failed");

        while (Date.now() < deadline) {
            const response = await fetchWithTimeout("/auth/status");

            if (!response.ok) throw new Error("Approval check failed");

            const result = await response.json();

            if (result.status === "approved") {
                list.textContent = "Connected to MujjuX.";
                await loadFiles();
                return;
            }

            if (result.status === "denied") {
                list.textContent = "Access denied by phone owner.";
                return;
            }

            list.textContent = "Waiting for phone approval...";

            await new Promise(resolve => setTimeout(resolve, 1500));
        }

        list.textContent =
            "Approval timed out. Tap Reconnect to try again.";

    } catch (error) {
        list.textContent =
            error.name === "AbortError"
                ? "Connection timed out. Check Wi-Fi and tap Reconnect."
                : "Unable to connect. Check phone server and Wi-Fi.";
    } finally {
        connecting = false;
        if (button) button.disabled = false;
    }
}

function formatSize(bytes) {
    if (bytes < 1024) return bytes + " B";
    if (bytes < 1024 * 1024)
        return (bytes / 1024).toFixed(2) + " KB";
    if (bytes < 1024 * 1024 * 1024)
        return (bytes / (1024 * 1024)).toFixed(2) + " MB";

    return (bytes / (1024 * 1024 * 1024)).toFixed(2) + " GB";
}

async function loadFiles() {
    if (uploadInProgress || loadingFiles) return;
    loadingFiles = true;
    const list = document.getElementById("fileList");
    list.textContent = "Loading files...";

    try {
        const response = await api("/api/files");

        if (!response.ok) throw new Error("Server error");

        const files = await response.json();
        list.replaceChildren();

        files.forEach(file => {
            const item = document.createElement("div");
            item.className = "file";

            const info = document.createElement("div");
            info.className = "file-info";

            const name = document.createElement("strong");
            name.textContent = file.name;

            const size = document.createElement("small");
            size.className = "file-size";
            size.textContent = formatSize(Number(file.size) || 0);

            const hint = document.createElement("small");
            hint.className = "file-hint";
            hint.textContent = "Hold 1 sec to delete";

            info.append(name, size, hint);

            info.title = "Press and hold for 800 ms to delete";
            info.style.userSelect = "none";
            info.style.webkitUserSelect = "none";

            let holdTimer = null;

            const deleteButton = document.createElement("button");
            deleteButton.type = "button";
            deleteButton.textContent = "Delete";
            deleteButton.style.display = "none";
            deleteButton.style.marginLeft = "8px";
            deleteButton.style.padding = "8px 12px";
            deleteButton.style.background = "#dc2626";
            deleteButton.style.color = "#ffffff";
            deleteButton.style.border = "0";
            deleteButton.style.borderRadius = "6px";
            deleteButton.addEventListener("click", () => {
                deleteFile(file.path || file.name);
            });

            const clearHold = () => {
                if (holdTimer !== null) {
                    clearTimeout(holdTimer);
                    holdTimer = null;
                }
            };

            info.addEventListener("pointerdown", () => {
                clearHold();
                holdTimer = setTimeout(() => {
                    holdTimer = null;
                    deleteButton.style.display = "inline-block";
                }, 800);
            });

            ["pointerup", "pointerleave", "pointercancel"]
                .forEach(eventName =>
                    info.addEventListener(eventName, clearHold)
                );

            info.addEventListener("contextmenu", event => {
                event.preventDefault();
            });

            const download = document.createElement("a");
            download.href = "/download?path=" + encodeURIComponent(file.path || file.name);

            download.textContent = "Download";

            item.append(info, download, deleteButton);
            list.appendChild(item);
        });

        if (!files.length) {
            list.textContent = "No files found.";
        }

        filterFiles();

    } catch (error) {
        list.textContent = "Unable to connect to mobile server.";
    }
}

async function deleteFile(path) {
    if (uploadInProgress || loadingFiles) return;
    if (!confirm('Permanently delete "' + path + '"?')) return;

    try {
        const response = await api(
            "/delete?path=" + encodeURIComponent(path),
            { method: "POST" }
        );

        if (!response.ok) {
            throw new Error(await response.text() || "Delete failed");
        }

        alert("File deleted successfully.");
        await loadFiles();
    } catch (error) {
        alert("Delete failed: " + error.message);
    }
}

function filterFiles() {
    const query = document.getElementById("search")
        .value.toLowerCase();

    document.querySelectorAll(".file").forEach(item => {
        item.style.display =
            item.textContent.toLowerCase().includes(query)
                ? "flex"
                : "none";
    });
}

function uploadOne(file, index, total) {
    return new Promise((resolve, reject) => {
        const xhr = new XMLHttpRequest();
        currentUpload = xhr;

        const data = new FormData();
        data.append("file", file, file.name);
        data.append("filename", file.name);

        let previousLoaded = 0;
        let previousTime = Date.now();

        xhr.open("POST", "/upload", true);
        xhr.upload.onprogress = event => {
            if (!event.lengthComputable) return;

            const percent = Math.round(
                (event.loaded / event.total) * 100
            );

            const fileProgress = Math.min(
                file.size,
                Math.round(file.size * event.loaded / event.total)
            );

            const now = Date.now();
            const elapsed = (now - previousTime) / 1000;

            if (elapsed >= 0.5) {
                const speed = (event.loaded - previousLoaded) / elapsed;

                document.getElementById("uploadSpeed").textContent =
                    "Speed: " + formatSize(speed) + "/s";

                previousLoaded = event.loaded;
                previousTime = now;
            }

            document.getElementById("uploadProgress").value = percent;
            document.getElementById("progressPercent").textContent =
                percent + "%";

            document.getElementById("progressSize").textContent =
                formatSize(fileProgress) + " / " + formatSize(file.size);

            document.getElementById("uploadStatus").textContent =
                event.loaded >= event.total
                    ? "Finishing upload: " + file.name
                    : "Uploading " + (index + 1) + "/" + total +
                      ": " + file.name;
        };

        xhr.onload = () => {
            currentUpload = null;

            if (xhr.status >= 200 && xhr.status < 300) {
                resolve();
            } else {
                reject(new Error(
                    xhr.responseText || "HTTP " + xhr.status
                ));
            }
        };

        xhr.onerror = () => {
            currentUpload = null;
            reject(new Error("Network connection failed"));
        };

        xhr.onabort = () => {
            currentUpload = null;
            reject(new Error("Upload cancelled"));
        };

        xhr.send(data);
    });
}

async function uploadFiles() {
    if (uploadInProgress) return;
    const input = document.getElementById("files");
    const files = Array.from(input.files);

    const status = document.getElementById("uploadStatus");
    const progressContainer =
        document.getElementById("progressContainer");

    const uploadButton = document.getElementById("uploadButton");
    const cancelButton = document.getElementById("cancelButton");

    if (!files.length) {
        status.textContent = "Select files first.";
        return;
    }

    const maxUploadBytes = 10 * 1024 * 1024 * 1024;
    const oversizedFiles = files.filter(file => file.size > maxUploadBytes);

    if (oversizedFiles.length > 0) {
        status.textContent =
            "Upload limit is 10 GB per file. Too large: " +
            oversizedFiles.map(file => file.name).join(", ");
        return;
    }

    cancelRequested = false;
    uploadInProgress = true;

    uploadButton.disabled = true;
    cancelButton.disabled = false;
    progressContainer.hidden = false;

    let successful = 0;
    let failed = 0;

    for (let i = 0; i < files.length; i++) {
        if (cancelRequested) break;

        const file = files[i];

        document.getElementById("uploadProgress").value = 0;
        document.getElementById("progressPercent").textContent = "0%";
        document.getElementById("progressSize").textContent =
            "0 MB / " + formatSize(file.size);

        document.getElementById("uploadSpeed").textContent =
            "Speed: Calculating...";

        try {
            await uploadOne(file, i, files.length);
            successful++;

            status.textContent =
                "Uploaded: " + file.name +
                " (" + successful + "/" + files.length + ")";

        } catch (error) {
            if (cancelRequested) break;

            failed++;
            status.textContent =
                "Failed: " + file.name + " — " + error.message;
        }
    }

    currentUpload = null;
    uploadInProgress = false;
    uploadButton.disabled = false;
    cancelButton.disabled = true;

    if (cancelRequested) {
        status.textContent =
            "Upload cancelled. Successful: " + successful +
            ", Failed: " + failed;
    } else {
        status.textContent =
            "Upload finished. Successful: " + successful +
            ", Failed: " + failed;
    }

    if (successful > 0 || cancelRequested) {
        await loadFiles();
    }
}

function cancelUpload() {
    cancelRequested = true;

    if (currentUpload) {
        currentUpload.abort();
    }

    document.getElementById("cancelButton").disabled = true;
    document.getElementById("uploadStatus").textContent =
        "Cancelling upload...";
}

document.getElementById("search")
    .addEventListener("input", filterFiles);

connectToMobile();
