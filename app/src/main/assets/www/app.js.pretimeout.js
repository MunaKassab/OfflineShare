let currentUpload = null;
let cancelRequested = false;

function api(url, options = {}) {
    return fetch(url, {
        ...options,
        credentials: "same-origin"
    });
}

async function connectToMobile() {
    const list = document.getElementById("fileList");
    list.textContent = "Requesting permission from phone...";

    try {
        const request = await fetch("/auth/request", {
            credentials: "same-origin"
        });
        if (!request.ok) throw new Error("Request failed");

        while (true) {
            const response = await fetch("/auth/status", {
                credentials: "same-origin"
            });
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
    } catch (error) {
        list.textContent = "Unable to connect. Check phone server and Wi-Fi.";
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

            info.append(name, size);

            const download = document.createElement("a");
            download.href = "/download?name=" + encodeURIComponent(file.name);

            download.textContent = "Download";

            item.append(info, download);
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
                "Uploading " + (index + 1) + "/" + total +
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

    cancelRequested = false;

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

    if (successful > 0) {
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
