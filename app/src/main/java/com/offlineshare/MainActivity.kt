package com.offlineshare

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.view.View
import android.util.Log
import android.widget.ScrollView
import androidx.documentfile.provider.DocumentFile
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import fi.iki.elonen.NanoHTTPD

class MainActivity : AppCompatActivity() {

    private lateinit var storage: StorageManager
    private lateinit var status: TextView
    private lateinit var address: TextView
    private lateinit var folderInfo: TextView
    private var folderBrowser: LinearLayout? = null
    private var folderLocation: TextView? = null
    private var folderBack: Button? = null
    private var currentFolder: DocumentFile? = null
    private var currentFolderPath = ""
    private var browserRootUri: Uri? = null
    private val folderNavigation = mutableListOf<Pair<DocumentFile, String>>()

    private var server: FileServer? = null
    private val pendingSharedUris = mutableListOf<Uri>()
    private val approvalHandler = Handler(Looper.getMainLooper())
    private var activeApprovalIp: String? = null
    private lateinit var approvalPoll: Runnable

    private val folderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    storage.saveFolder(uri)
                    resetFolderBrowser()
                    status.text = "Shared folder selected"
                    status.setTextColor(Color.GREEN)
                    if (pendingSharedUris.isNotEmpty()) {
                        val files = pendingSharedUris.toList()
                        pendingSharedUris.clear()
                        uploadFilesToFolder(files)
                    }
                } catch (e: Exception) {
                    status.text = "Folder permission failed"
                    status.setTextColor(Color.RED)
                }
            }
        }

    private val uploadPicker =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
            if (uris.isNotEmpty()) {
                uploadFilesToFolder(uris)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val oldHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val file = java.io.File(filesDir, "mujjux-crash.txt")
                file.writeText(Log.getStackTraceString(error))
            } catch (_: Exception) {}
            oldHandler?.uncaughtException(thread, error)
        }

        storage = StorageManager(this)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(20, 18, 20, 20)
            setBackgroundColor(Color.rgb(16, 24, 32))
        }

        fun addView(view: android.view.View, bottom: Int = 12) {
            layout.addView(view, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = bottom })
        }

        fun circle(color: Int) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.offlineshare_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(44, 44)
        }

        val title = TextView(this).apply {
            text = "  MujjuX"
            textSize = 23f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val settings = TextView(this).apply {
            text = "⚙"
            textSize = 27f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(12, 4, 4, 4)
        }

        header.addView(logo)
        header.addView(title)
        header.addView(settings)
        addView(header, 22)

        status = TextView(this).apply {
            text = "●  Server: Stopped"
            textSize = 16f
            setTextColor(Color.RED)
            gravity = Gravity.CENTER_VERTICAL
        }

        val power = TextView(this).apply {
            text = "⏻"
            textSize = 29f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = circle(Color.rgb(210, 65, 65))
            layoutParams = LinearLayout.LayoutParams(54, 54)
        }

        val serverRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        serverRow.addView(status, LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        serverRow.addView(power)
        addView(serverRow, 16)

        address = TextView(this).apply {
            text = "Server stopped"
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(0, 5, 0, 5)
        }
        addView(address, 4)

        val copyLink = Button(this).apply {
            text = "COPY LINK"
            isEnabled = false
        }
        addView(copyLink, 14)

        folderInfo = TextView(this).apply {
            text = "Shared folder: Not selected"
            textSize = 14f
            setTextColor(Color.LTGRAY)
        }
        addView(folderInfo, 8)

        val choose = Button(this).apply {
            text = "CHANGE SHARED FOLDER"
        }
        addView(choose, 8)

        val upload = Button(this).apply {
            text = "＋  UPLOAD FILES"
            textSize = 16f
        }
        addView(upload, 0)

        val browserTitle = TextView(this).apply {
            text = "SHARED FOLDER CONTENTS"
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(0, 18, 0, 8)
        }
        addView(browserTitle, 4)

        folderBack = Button(this).apply {
            text = "← BACK"
            visibility = View.GONE
            setOnClickListener {
                if (folderNavigation.isNotEmpty()) {
                    val previous = folderNavigation.removeAt(folderNavigation.lastIndex)
                    currentFolder = previous.first
                    currentFolderPath = previous.second
                    refreshFolderBrowser()
                }
            }
        }
        addView(folderBack!!, 4)

        folderLocation = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(0, 4, 0, 10)
        }
        addView(folderLocation!!, 4)

        folderBrowser = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        addView(folderBrowser!!, 12)
        refreshFolderBrowser()

        var fullAccessUrl: String? = null


        fun showApproval(ip: String) {
            if (activeApprovalIp == ip) return
            activeApprovalIp = ip

            AlertDialog.Builder(this)
                .setTitle("MujjuX Connection Request")
                .setMessage("PC device wants to connect.\n\nIP Address: $ip\n\nAllow access for 1 hour?")
                .setCancelable(false)
                .setPositiveButton("ALLOW") { _, _ ->
                    server?.approveDevice(ip, true)
                    status.text = "●  PC approved: $ip"
                    status.setTextColor(Color.GREEN)
                }
                .setNegativeButton("DENY") { _, _ ->
                    server?.approveDevice(ip, false)
                    status.text = "●  PC request denied"
                    status.setTextColor(Color.RED)
                }
                .setOnDismissListener {
                    activeApprovalIp = null
                }
                .show()
        }

        approvalPoll = object : Runnable {
            override fun run() {
                val currentServer = server
                if (currentServer != null) {
                    currentServer.pendingRequests()
                        .firstOrNull()
                        ?.let { showApproval(it) }

                    approvalHandler.postDelayed(this, 1200)
                }
            }
        }

        fun startServer() {
            if (server != null) {
                status.text = "●  Server is already running"
                return
            }

            if (!storage.hasFolder()) {
                status.text = "●  Select a shared folder first"
                status.setTextColor(Color.YELLOW)
                return
            }

            val newServer = FileServer(this, storage)
            try {
                newServer.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)

                val actualPort = newServer.listeningPort
                if (actualPort <= 0) {
                    throw IllegalStateException("Server port unavailable")
                }

                server = newServer
                val ip = NetworkManager(this).getLocalIp()

                if (ip != null) {
                    fullAccessUrl = "http://$ip:$actualPort"
                    address.text = "PC: http://$ip:$actualPort"
                    copyLink.isEnabled = true
                } else {
                    fullAccessUrl = null
                    address.text = "IP not detected. Check Wi-Fi."
                    copyLink.isEnabled = false
                }

                approvalHandler.removeCallbacks(approvalPoll)
                approvalHandler.post(approvalPoll)
                status.text = "●  Server Running"
                status.setTextColor(Color.rgb(70, 210, 120))
                power.background = circle(Color.rgb(0, 170, 130))
            } catch (e: Exception) {
                try {
                    newServer.stop()
                } catch (_: Exception) {
                }
                server = null
                fullAccessUrl = null
                address.text = "Server stopped"
                copyLink.isEnabled = false
                status.text = "●  Server failed: ${e.message}"
                status.setTextColor(Color.RED)
            }
        }

        fun stopServer() {
            approvalHandler.removeCallbacks(approvalPoll)
            try {
                server?.stop()
            } catch (e: Exception) {
                android.util.Log.e("OfflineShare", "Server stop failed", e)
            } finally {
                server = null
            }
            fullAccessUrl = null
            address.text = "Server stopped"
            status.text = "●  Server: Stopped"
            status.setTextColor(Color.RED)
            power.background = circle(Color.rgb(210, 65, 65))
            copyLink.isEnabled = false
        }

        power.setOnClickListener {
            if (server == null) startServer() else stopServer()
        }

        copyLink.setOnClickListener {
            fullAccessUrl?.let { link ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("MujjuX link", link))
                status.text = "●  Secure link copied"
                status.setTextColor(Color.GREEN)
            }
        }

        choose.setOnClickListener { folderPicker.launch(null) }

        upload.setOnClickListener {
            if (!storage.hasFolder()) {
                status.text = "●  Please select shared folder first"
                status.setTextColor(Color.YELLOW)
            } else {
                uploadPicker.launch(
                    PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.ImageAndVideo
                    )
                )
            }
        }

        settings.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Server Settings")
                .setItems(
                    arrayOf(
                        "Pause Server",
                        "Resume Server",
                        "Restart Server",
                        "Stop Server"
                    )
                ) { _, which ->
                    when (which) {
                        0 -> {
                            approvalHandler.removeCallbacks(approvalPoll)
                            server?.pauseServer()
                            status.text = "●  Server Paused"
                            status.setTextColor(Color.YELLOW)
                        }
                        1 -> {
                            server?.resumeServer()
                            approvalHandler.removeCallbacks(approvalPoll)
                            approvalHandler.post(approvalPoll)
                            status.text = "●  Server Running"
                            status.setTextColor(Color.GREEN)
                        }
                        2 -> {
                            stopServer()
                            startServer()
                        }
                        3 -> stopServer()
                    }
                }
                .show()
        }

        val pageScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(layout)
        }

        setContentView(pageScroll)

        val crashFile = java.io.File(filesDir, "mujjux-crash.txt")
        if (crashFile.exists()) {
            val crashText = runCatching { crashFile.readText() }
                .getOrDefault("Unable to read crash log")

            AlertDialog.Builder(this)
                .setTitle("Previous Crash Log")
                .setMessage(crashText.take(6000))
                .setPositiveButton("COPY") { _, _ ->
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Crash Log", crashText))
                }
                .setNegativeButton("CLOSE", null)
                .show()
        }

        folderInfo.text = "Shared folder: ${storage.getFolder()?.name ?: "Not selected"}"
        refreshFolderBrowser()
        handleIncomingShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShare(intent)
    }


    private fun resetFolderBrowser() {
        currentFolder = storage.getFolder()
        currentFolderPath = ""
        browserRootUri = currentFolder?.uri
        folderNavigation.clear()
        refreshFolderBrowser()
    }

    private fun refreshFolderBrowser() {
        val root = storage.getFolder()
        val browser = folderBrowser ?: return

        if (root == null) {
            browser.removeAllViews()
            folderLocation?.text = "Select a shared folder to browse its contents"
            folderBack?.visibility = View.GONE
            return
        }

        if (browserRootUri != root.uri) {
            browserRootUri = root.uri
            currentFolder = root
            currentFolderPath = ""
            folderNavigation.clear()
        }

        val folder = currentFolder ?: root
        folderLocation?.text =
            if (currentFolderPath.isBlank()) root.name ?: "Shared folder"
            else "${root.name ?: "Shared folder"} / $currentFolderPath"

        folderBack?.visibility =
            if (folderNavigation.isEmpty()) View.GONE else View.VISIBLE

        browser.removeAllViews()

        val items = try {
            folder.listFiles().sortedWith(
                compareBy<DocumentFile> { !it.isDirectory }
                    .thenBy { it.name?.lowercase() ?: "" }
            )
        } catch (_: Exception) {
            emptyList()
        }

        if (items.isEmpty()) {
            browser.addView(TextView(this).apply {
                text = "This folder is empty"
                textSize = 14f
                setTextColor(Color.LTGRAY)
                setPadding(8, 18, 8, 18)
            })
            return
        }

        items.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(8, 10, 8, 10)
                setBackgroundColor(Color.rgb(25, 35, 45))
            }

            val symbol = TextView(this).apply {
                text = when {
                    item.isDirectory -> "📁"
                    item.type?.startsWith("image/") == true -> "🖼️"
                    item.type?.startsWith("video/") == true -> "🎬"
                    item.type?.startsWith("audio/") == true -> "🎵"
                    else -> "📄"
                }
                textSize = 27f
                gravity = android.view.Gravity.CENTER
            }
            row.addView(symbol, LinearLayout.LayoutParams(52, 48))

            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(8, 0, 4, 0)
            }

            details.addView(TextView(this).apply {
                text = item.name ?: "Unnamed"
                textSize = 14f
                setTextColor(Color.WHITE)
            })

            details.addView(TextView(this).apply {
                text = if (item.isDirectory) "Folder"
                    else "${item.type ?: "File"} • ${android.text.format.Formatter.formatShortFileSize(this@MainActivity, item.length())}"
                textSize = 11f
                setTextColor(Color.LTGRAY)
            })

            row.addView(details, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ))

            row.setOnClickListener {
                if (item.isDirectory) {
                    folderNavigation.add(currentFolder!! to currentFolderPath)
                    currentFolder = item
                    currentFolderPath =
                        if (currentFolderPath.isBlank()) item.name ?: ""
                        else "$currentFolderPath/${item.name ?: ""}"
                    refreshFolderBrowser()
                } else if (item.isFile) {
                    try {
                        val open = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(item.uri, item.type ?: "*/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(open, "Open file"))
                    } catch (_: Exception) {
                        status.text = "No app available to open this file"
                        status.setTextColor(Color.YELLOW)
                    }
                }
            }

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 5
            }
            browser.addView(row, params)
        }
    }

    private fun handleIncomingShare(incoming: Intent?) {
        if (incoming == null) return

        val uris = mutableListOf<Uri>()

        when (incoming.action) {
            Intent.ACTION_SEND -> {
                val uri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (uri != null) uris.add(uri)
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                val shared = incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                if (shared != null) uris.addAll(shared)
            }
        }

        incoming.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { uris.add(it) }
            }
        }

        val files = uris.distinct()
        if (files.isEmpty()) return

        if (!storage.hasFolder()) {
            pendingSharedUris.addAll(files)
            status.text = "Select shared folder to receive shared files"
            status.setTextColor(Color.YELLOW)
            return
        }

        uploadFilesToFolder(files)
    }

    private fun uploadFilesToFolder(uris: List<Uri>) {
        status.text = "Uploading ${uris.size} file(s)..."
        status.setTextColor(Color.YELLOW)

        Thread {
            var success = 0
            var failed = 0

            for (uri in uris) {
                var target: androidx.documentfile.provider.DocumentFile? = null

                try {
                    val name = getFileName(uri)
                    val mime = contentResolver.getType(uri)
                        ?: "application/octet-stream"

                    val createdTarget = storage.createFile(name, mime)
                        ?: throw Exception("Cannot create destination file")
                    target = createdTarget

                    contentResolver.openInputStream(uri).use { input ->
                        if (input == null) {
                            throw Exception("Cannot read selected file")
                        }

                        storage.openOutput(createdTarget.uri).use { output ->
                            if (output == null) {
                                throw Exception("Cannot write destination file")
                            }

                            input.copyTo(output, 64 * 1024)
                        }
                    }

                    success++
                } catch (e: Exception) {
                    target?.delete()
                    failed++
                }
            }

            runOnUiThread {
                status.text =
                    "Upload complete: $success successful, $failed failed"
                status.setTextColor(
                    if (failed == 0) Color.GREEN else Color.YELLOW
                )
            }
        }.start()
    }

    private fun getFileName(uri: Uri): String {
        var name = "MujjuX_${System.currentTimeMillis()}"

        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && index >= 0) {
                name = cursor.getString(index) ?: name
            }
        }

        return name
    }

    override fun onDestroy() {
        approvalHandler.removeCallbacksAndMessages(null)
        server?.stop()
        server = null
        super.onDestroy()
    }
}
