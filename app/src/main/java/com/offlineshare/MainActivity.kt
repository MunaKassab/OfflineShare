package com.offlineshare

import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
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
        val start = makeButton("START SERVER")
        val pause = makeButton("PAUSE SERVER")
        val resume = makeButton("RESUME SERVER")
        val stop = makeButton("STOP SERVER")

        pause.isEnabled = false
        resume.isEnabled = false
        stop.isEnabled = false

        choose.setOnClickListener {
            folderPicker.launch(null)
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
                    address.text =
                        "Open on PC:\nhttp://$ip:8080/?token=${newServer.accessToken()}"
                } else {
                    address.text =
                        "Server started on port 8080\nConnect PC to phone hotspot"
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

            start.isEnabled = true
            pause.isEnabled = false
            resume.isEnabled = false
            stop.isEnabled = false
        }

        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(status)
        layout.addView(address)
        layout.addView(choose)
        layout.addView(start)
        layout.addView(pause)
        layout.addView(resume)
        layout.addView(stop)

        setContentView(layout)
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        super.onDestroy()
    }
}
