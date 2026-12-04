package com.offlineshare

import android.content.Context
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class FileServer(
    private val context: Context,
    private val storage: StorageManager,
    port: Int = 0
) : NanoHTTPD("0.0.0.0", port) {

    private val approvalTime = 60 * 60 * 1000L
    private val maxUploadBytes = 10L * 1024 * 1024 * 1024

    @Volatile private var paused = false

    private val pending = ConcurrentHashMap<String, Long>()
    private val approved = ConcurrentHashMap<String, Long>()
    private val denied = ConcurrentHashMap<String, Long>()
    private val sessions = ConcurrentHashMap<String, Long>()
    private val sessionTokens = ConcurrentHashMap<String, String>()

    fun pauseServer() {
        paused = true
    }

    fun resumeServer() {
        paused = false
    }

    fun pendingRequests(): List<String> {
        cleanExpired()
        return pending.keys().toList()
    }

    fun approveDevice(ip: String, allow: Boolean) {
        synchronized(sessionTokens) {
            pending.remove(ip)

            val oldToken = sessionTokens.remove(ip)
            if (oldToken != null) {
                sessions.remove(oldToken)
            }

            if (allow) {
                denied.remove(ip)
                approved[ip] = System.currentTimeMillis() + approvalTime
            } else {
                approved.remove(ip)
                denied[ip] = System.currentTimeMillis() + approvalTime
            }
        }
    }

    private fun cleanExpired() {
        val now = System.currentTimeMillis()
        pending.entries.removeIf { now - it.value > approvalTime }
        approved.entries.removeIf { it.value < now }
        denied.entries.removeIf { it.value < now }

        synchronized(sessionTokens) {
            sessions.entries.removeIf { it.value < now }
            sessionTokens.entries.removeIf { (_, token) ->
                sessions[token]?.let { it > now } != true
            }
        }
    }

    override fun serve(session: IHTTPSession): Response {
        if (paused) {
            return newFixedLengthResponse(
                Response.Status.SERVICE_UNAVAILABLE,
                MIME_PLAINTEXT,
                "Server paused"
            )
        }

        return try {
            val ip = session.remoteIpAddress

            when (session.uri) {
                "/auth/request" -> requestApproval(ip)
                "/auth/status" -> approvalStatus(ip)
                "/" -> serveAsset("index.html", "text/html")
                "/style.css" -> serveAsset("style.css", "text/css")
                "/app.js" -> serveAsset("app.js", "application/javascript")
                else -> {
                    if (!hasValidSession(session)) {
                        unauthorized()
                    } else {
                        when (session.uri) {
                            "/api/files" -> listFiles()
                            "/download" -> downloadFile(session)
                            "/upload" -> uploadFile(session)
                            "/delete" -> deleteFile(session)
                            else -> newFixedLengthResponse(
                                Response.Status.NOT_FOUND,
                                MIME_PLAINTEXT,
                                "Not found"
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                MIME_PLAINTEXT,
                "Internal server error"
            )
        }
    }

    private fun requestApproval(ip: String): Response {
        cleanExpired()

        if (denied[ip]?.let { it > System.currentTimeMillis() } == true) {
            return jsonResponse(JSONObject().put("status", "denied"))
        }

        if (approved[ip]?.let { it > System.currentTimeMillis() } == true) {
            return jsonResponse(JSONObject().put("status", "approved"))
        }

        pending.putIfAbsent(ip, System.currentTimeMillis())

        return jsonResponse(
            JSONObject().put("status", "pending")
        )
    }

    private fun approvalStatus(ip: String): Response {
        cleanExpired()

        if (denied[ip]?.let { it > System.currentTimeMillis() } == true) {
            return jsonResponse(JSONObject().put("status", "denied"))
        }

        val expiry = approved[ip]
        if (expiry == null || expiry <= System.currentTimeMillis()) {
            return jsonResponse(
                JSONObject().put("status", "pending")
            )
        }

        val now = System.currentTimeMillis()

        val sessionToken = synchronized(sessionTokens) {
            val existing = sessionTokens[ip]

            if (existing != null && sessions[existing]?.let { it > now } == true) {
                existing
            } else {
                UUID.randomUUID().toString().also { token ->
                    sessions[token] = expiry
                    sessionTokens[ip] = token
                }
            }
        }

        val response = jsonResponse(
            JSONObject().put("status", "approved")
        )

        response.addHeader(
            "Set-Cookie",
            "mujjux_session=$sessionToken; HttpOnly; SameSite=Strict; Path=/; Max-Age=3600"
        )

        return response
    }

    private fun hasValidSession(session: IHTTPSession): Boolean {
        cleanExpired()

        val cookie = session.headers["cookie"] ?: return false
        val token = cookie.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("mujjux_session=") }
            ?.substringAfter("=")
            ?: return false

        return sessions[token]?.let {
            it > System.currentTimeMillis()
        } == true
    }

    private fun jsonResponse(json: JSONObject): Response {
        return newFixedLengthResponse(
            Response.Status.OK,
            "application/json",
            json.toString()
        )
    }

    private fun unauthorized(): Response {
        return newFixedLengthResponse(
            Response.Status.UNAUTHORIZED,
            MIME_PLAINTEXT,
            "Device approval required"
        )
    }

    private fun serveAsset(name: String, mime: String): Response {
        val input = context.assets.open("www/$name")
        return newChunkedResponse(Response.Status.OK, mime, input)
    }

    private fun listFiles(): Response {
        val array = JSONArray()

        storage.listSharedFiles().forEach { (file, path) ->
            array.put(
                JSONObject().apply {
                    put("name", file.name ?: "")
                    put("path", path)
                    put("size", file.length())
                }
            )
        }

        return newFixedLengthResponse(
            Response.Status.OK,
            "application/json",
            array.toString()
        )
    }

    private fun skipFully(input: InputStream, amount: Long): Boolean {
        var remaining = amount

        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                if (input.read() == -1) return false
                remaining--
            }
        }

        return true
    }

    private fun downloadFile(session: IHTTPSession): Response {
        val path = session.parms["path"] ?: session.parms["name"]
            ?: return error("Missing path")

        val file = storage.findSharedFile(path)
            ?: return error("File not found")

        val size = file.length()
        val mime = file.type ?: "application/octet-stream"
        val rangeHeader = session.headers["range"]

        var start = 0L
        var end = size - 1
        var partial = false

        if (rangeHeader != null) {
            val match = Regex("^bytes=(\\d*)-(\\d*)$")
                .matchEntire(rangeHeader.trim())

            if (match == null || size <= 0) return rangeError(size)

            val first = match.groupValues[1]
            val last = match.groupValues[2]

            if (first.isEmpty()) {
                val suffixLength = last.toLongOrNull()
                    ?: return rangeError(size)

                if (suffixLength <= 0) return rangeError(size)
                start = (size - suffixLength).coerceAtLeast(0)
            } else {
                start = first.toLongOrNull()
                    ?: return rangeError(size)

                if (last.isNotEmpty()) {
                    end = last.toLongOrNull()
                        ?: return rangeError(size)
                }
            }

            if (start >= size || end < start) return rangeError(size)

            end = end.coerceAtMost(size - 1)
            partial = true
        }

        val input = storage.openFile(file.uri)
            ?: return error("Cannot open file")

        if (!skipFully(input, start)) {
            input.close()
            return error("Cannot seek to requested position")
        }

        val contentLength = if (size == 0L) 0L else end - start + 1

        val response = newFixedLengthResponse(
            if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK,
            mime,
            input,
            contentLength
        )

        response.addHeader("Accept-Ranges", "bytes")

        if (partial) {
            response.addHeader(
                "Content-Range",
                "bytes $start-$end/$size"
            )
        }

        val safeName = (file.name ?: "download")
            .replace("\"", "")
            .replace("\r", "")
            .replace("\n", "")

        response.addHeader(
            "Content-Disposition",
            "attachment; filename=\"$safeName\""
        )

        return response
    }

    private fun rangeError(size: Long): Response {
        val response = newFixedLengthResponse(
            Response.Status.RANGE_NOT_SATISFIABLE,
            MIME_PLAINTEXT,
            "Requested range not satisfiable"
        )

        response.addHeader("Content-Range", "bytes */$size")
        return response
    }

    private fun deleteFile(session: IHTTPSession): Response {
        if (session.method != Method.POST) {
            return error("POST required")
        }

        val path = session.parms["path"] ?: session.parms["name"]
            ?: return error("Missing path")

        return if (storage.deleteFile(path)) {
            newFixedLengthResponse(
                Response.Status.OK, MIME_PLAINTEXT, "File deleted"
            )
        } else {
            error("File not found or could not be deleted")
        }
    }

    private fun uploadFile(session: IHTTPSession): Response {
        if (session.method != Method.POST) {
            return error("POST required")
        }

        val requestLength = session.headers["content-length"]?.toLongOrNull()
            ?: return error("Missing or invalid Content-Length")

        if (requestLength <= 0) {
            return error("Invalid upload size")
        }

        if (requestLength > maxUploadBytes + 1024 * 1024) {
            return error("Upload limit is 10 GB per file")
        }

        val files = HashMap<String, String>()
        session.parseBody(files)

        val tempPath = files["file"] ?: return error("Missing upload file")
        val uploadName = session.parms["filename"]
            ?: return error("Missing filename")

        val cleanName = uploadName.substringAfterLast('/')
            .substringAfterLast('\\')
            .take(180)

        if (cleanName.isBlank() || cleanName == "." || cleanName == "..") {
            return error("Invalid filename")
        }

        val tempFile = File(tempPath)

        if (!tempFile.exists() || !tempFile.isFile) {
            return error("Temporary upload file not found")
        }

        if (tempFile.length() > maxUploadBytes) {
            tempFile.delete()
            return error("Upload limit is 10 GB per file")
        }

        val target = storage.createFile(
            cleanName,
            "application/octet-stream"
        ) ?: return error("Cannot create file or filename already exists")

        try {
            val output = storage.openOutput(target.uri)
                ?: throw Exception("Cannot write file")

            tempFile.inputStream().use { source ->
                output.use { destination ->
                    source.copyTo(destination, 64 * 1024)
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }

        return newFixedLengthResponse(
            Response.Status.OK,
            MIME_PLAINTEXT,
            "Upload complete"
        )
    }

    private fun error(message: String): Response {
        return newFixedLengthResponse(
            Response.Status.BAD_REQUEST,
            MIME_PLAINTEXT,
            message
        )
    }
}
