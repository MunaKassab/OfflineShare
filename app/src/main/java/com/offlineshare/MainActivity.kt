package com.offlineshare

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import fi.iki.elonen.NanoHTTPD

class MainActivity : AppCompatActivity() {

    private lateinit var storage: StorageManager
    private lateinit var status: TextView
    private lateinit var address: TextView

    private var server: FileServer? = null

    private val folderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    storage.saveFolder(uri)
                    status.text = "Shared folder selected"
                    status.setTextColor(Color.GREEN)
                } catch (e: Exception) {
                    status.text = "Folder permission failed"
                    status.setTextColor(Color.RED)
                }
            }
        }

    private val uploadPicker =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                uploadFilesToFolder(uris)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        storage = StorageManager(this)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 30, 28, 30)
            setBackgroundColor(Color.rgb(16, 24, 32))
        }

        fun makeButton(label: String): Button {
            return Button(this).apply {
                text = label
            }
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.offlineshare_logo)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(150, 150)
        }

        val title = TextView(this).apply {
            text = "OfflineShare"
            textSize = 30f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "Transfer files without internet"
            textSize = 15f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }

        status = TextView(this).apply {
            text = "Server: Stopped"
            textSize = 18f
            setTextColor(Color.RED)
            gravity = Gravity.CENTER
            setPadding(0, 30, 0, 12)
        }

        address = TextView(this).apply {
            text = "No shared folder selected"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 20)
        }

        val choose = makeButton("SELECT SHARED FOLDER")
        val upload = makeButton("UPLOAD FILES")
        val start = makeButton("START SERVER")
        val pause = makeButton("PAUSE SERVER")
        val resume = makeButton("RESUME SERVER")
        val stop = makeButton("STOP SERVER")
        val copyLink = makeButton("COPY LINK")
        var fullAccessUrl: String? = null
        copyLink.isEnabled = false

        copyLink.setOnClickListener {
            val link = fullAccessUrl
            if (link != null) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("OfflineShare link", link))
                status.text = "Secure link copied"
                status.setTextColor(Color.GREEN)
            }
        }

        pause.isEnabled = false
        resume.isEnabled = false
        stop.isEnabled = false

        choose.setOnClickListener {
            folderPicker.launch(null)
        }

        upload.setOnClickListener {
            if (!storage.hasFolder()) {
                status.text = "Please select shared folder first"
                status.setTextColor(Color.YELLOW)
            } else {
                uploadPicker.launch(arrayOf("*/*"))
            }
        }

        start.setOnClickListener {
            if (!storage.hasFolder()) {
                status.text = "Please select a shared folder first"
                status.setTextColor(Color.YELLOW)
                return@setOnClickListener
            }

            try {
                val newServer = FileServer(this, storage)
                newServer.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
                server = newServer

                val ip = NetworkManager(this).getLocalIp()

                if (ip != null) {
                    fullAccessUrl = "http://$ip:8080/?token=${newServer.accessToken()}"
                    address.text = "PC: http://$ip:8080"
                    copyLink.isEnabled = true
                } else {
                    fullAccessUrl = null
                    address.text = "IP not detected. Check Wi-Fi connection."
                    copyLink.isEnabled = false
                }

                status.text = "Server: Running"
                status.setTextColor(Color.GREEN)

                start.isEnabled = false
                pause.isEnabled = true
                stop.isEnabled = true

            } catch (e: Exception) {
                status.text = "Server failed: ${e.message}"
                status.setTextColor(Color.RED)
            }
        }

        pause.setOnClickListener {
            server?.pauseServer()
            status.text = "Server: Paused"
            status.setTextColor(Color.YELLOW)
            pause.isEnabled = false
            resume.isEnabled = true
        }

        resume.setOnClickListener {
            server?.resumeServer()
            status.text = "Server: Running"
            status.setTextColor(Color.GREEN)
            pause.isEnabled = true
            resume.isEnabled = false
        }

        stop.setOnClickListener {
            server?.stop()
            server = null

            status.text = "Server: Stopped"
            status.setTextColor(Color.RED)
            address.text = "Server stopped"
            fullAccessUrl = null
            copyLink.isEnabled = false

            start.isEnabled = true
            pause.isEnabled = false
            resume.isEnabled = false
            stop.isEnabled = false
        }

        layout.addView(logo)
        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(status)
        layout.addView(address)
        layout.addView(copyLink)
        layout.addView(choose)
        layout.addView(upload)
        layout.addView(start)
        layout.addView(pause)
        layout.addView(resume)
        layout.addView(stop)

        setContentView(layout)
    }

    private fun uploadFilesToFolder(uris: List<Uri>) {
        status.text = "Uploading ${uris.size} file(s)..."
        status.setTextColor(Color.YELLOW)

        Thread {
            var success = 0
            var failed = 0

            for (uri in uris) {
                try {
                    val name = getFileName(uri)
                    val mime = contentResolver.getType(uri)
                        ?: "application/octet-stream"

                    val target = storage.createFile(name, mime)
                        ?: throw Exception("Cannot create destination file")

                    val input = contentResolver.openInputStream(uri)
                        ?: throw Exception("Cannot read selected file")

                    val output = storage.openOutput(target.uri)
                        ?: throw Exception("Cannot write destination file")

                    try {
                        input.use { source ->
                            output.use { destination ->
                                source.copyTo(destination, 64 * 1024)
                            }
                        }
                        success++
                    } catch (e: Exception) {
                        target.delete()
                        throw e
                    }

                } catch (e: Exception) {
                    failed++
                }
            }

            runOnUiThread {
                status.text = "Upload complete: $success successful, $failed failed"
                status.setTextColor(
                    if (failed == 0) Color.GREEN else Color.YELLOW
                )
            }
        }.start()
    }

    private fun getFileName(uri: Uri): String {
        var name = "OfflineShare_${System.currentTimeMillis()}"

        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && index >= 0) {
                name = cursor.getString(index) ?: name
            }
        }

        return name
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        super.onDestroy()
    }
}
