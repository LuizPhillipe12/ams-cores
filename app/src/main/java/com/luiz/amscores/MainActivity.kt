package com.luiz.amscores

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Typeface
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class MainActivity : Activity() {

    private data class Fil(val idx: String, val min: Int, val max: Int)

    // Perfis genéricos da Bambu (tray_info_idx) + faixa de temperatura
    private val types = linkedMapOf(
        "PLA" to Fil("GFL99", 190, 240),
        "PETG" to Fil("GFG99", 220, 260),
        "ABS" to Fil("GFB99", 240, 280),
        "ASA" to Fil("GFB98", 240, 280),
        "TPU" to Fil("GFU99", 200, 250)
    )

    private val REQ_PHOTO = 42
    private lateinit var photoFile: File
    private lateinit var spots: SpotView
    private val swatches = ArrayList<View>()
    private val hexViews = ArrayList<TextView>()
    private val spinners = ArrayList<Spinner>()
    private lateinit var ipField: EditText
    private lateinit var codeField: EditText
    private lateinit var serialField: EditText
    private lateinit var status: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        photoFile = File(File(cacheDir, "images").apply { mkdirs() }, "ams.jpg")
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(28), dp(16), dp(28))
        }
        setContentView(ScrollView(this).apply { addView(root) })

        root.addView(TextView(this).apply {
            text = "Cores do AMS"
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
        })
        root.addView(Button(this).apply {
            text = "📷  Tirar foto do AMS"
            setOnClickListener { takePhoto() }
        })

        spots = SpotView(this)
        spots.onChanged = { refreshColors() }
        root.addView(spots, LinearLayout.LayoutParams(MATCH, dp(320)))

        root.addView(TextView(this).apply {
            text = "Toque ou arraste cada bolinha para cima do carretel correspondente (1 a 4)."
            textSize = 13f
            setPadding(0, dp(6), 0, dp(10))
        })

        for (i in 0..3) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(TextView(this).apply { text = "Slot ${i + 1}"; textSize = 16f },
                LinearLayout.LayoutParams(dp(70), WRAP))
            val sw = View(this)
            swatches.add(sw)
            row.addView(sw, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) })
            val hx = TextView(this).apply {
                text = "#------"; textSize = 16f; typeface = Typeface.MONOSPACE
            }
            hexViews.add(hx)
            row.addView(hx, LinearLayout.LayoutParams(0, WRAP, 1f))
            val sp = Spinner(this)
            sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, types.keys.toList())
            spinners.add(sp)
            row.addView(sp)
            root.addView(row)
        }

        root.addView(TextView(this).apply {
            text = "Impressora (modo local)"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(20), 0, dp(4))
        })
        ipField = field(root, "IP da impressora (ex: 192.168.0.50)", prefs.getString("ip", ""), false)
        codeField = field(root, "Código de acesso", prefs.getString("code", ""), true)
        serialField = field(root, "Número de série", prefs.getString("serial", ""), false)

        root.addView(Button(this).apply {
            text = "Enviar cores para a impressora"
            setOnClickListener { send() }
        })
        status = TextView(this).apply { textSize = 15f; setPadding(0, dp(12), 0, 0) }
        root.addView(status)
    }

    private fun field(root: LinearLayout, hint: String, value: String?, secret: Boolean): EditText {
        val e = EditText(this).apply {
            this.hint = hint
            setText(value ?: "")
            setSingleLine(true)
            inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT
        }
        root.addView(e)
        return e
    }

    private fun takePhoto() {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", photoFile)
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivityForResult(i, REQ_PHOTO)
        } catch (e: ActivityNotFoundException) {
            status.text = "❌ Não achei um app de câmera."
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PHOTO && resultCode == RESULT_OK) {
            val bmp = loadPhoto()
            if (bmp == null) {
                status.text = "❌ Não consegui abrir a foto."
            } else {
                spots.bitmap = bmp
                refreshColors()
                status.text = "Ajuste as bolinhas e envie."
            }
        }
    }

    private fun loadPhoto(): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(photoFile.path, bounds)
        var s = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / s > 1600) s *= 2
        val bmp = BitmapFactory.decodeFile(photoFile.path,
            BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        val deg = when (ExifInterface(photoFile.path).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (deg == 0f) return bmp
        val m = Matrix().apply { postRotate(deg) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    private fun hexOf(color: Int) = String.format("%02X%02X%02X",
        (color shr 16) and 0xFF, (color shr 8) and 0xFF, color and 0xFF)

    private fun refreshColors() {
        for (i in 0..3) {
            val c = spots.sample(i)
            swatches[i].setBackgroundColor(c)
            hexViews[i].text = "#" + hexOf(c)
        }
    }

    private fun send() {
        val host = ipField.text.toString().trim()
        val code = codeField.text.toString().trim()
        val serial = serialField.text.toString().trim()
        if (host.isEmpty() || code.isEmpty() || serial.isEmpty()) {
            status.text = "Preencha IP, código de acesso e número de série."
            return
        }
        getSharedPreferences("cfg", MODE_PRIVATE).edit()
            .putString("ip", host).putString("code", code).putString("serial", serial).apply()

        val hexes = (0..3).map { hexOf(spots.sample(it)) }
        val names = (0..3).map { spinners[it].selectedItem.toString() }
        status.text = "Conectando…"

        Thread {
            try {
                val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                    override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?) {}
                    override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?) {}
                    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                })
                val ssl = SSLContext.getInstance("TLS")
                ssl.init(null, trustAll, SecureRandom())

                val opts = MqttConnectOptions()
                opts.setUserName("bblp")
                opts.setPassword(code.toCharArray())
                opts.setSocketFactory(ssl.socketFactory)
                opts.setHttpsHostnameVerificationEnabled(false)
                opts.setConnectionTimeout(10)
                opts.setCleanSession(true)

                val client = MqttClient("ssl://$host:8883",
                    "ams-" + System.currentTimeMillis(), MemoryPersistence())
                client.connect(opts)

                for (i in 0..3) {
                    val f = types[names[i]]!!
                    val payload = JSONObject().put("print", JSONObject()
                        .put("sequence_id", "0")
                        .put("command", "ams_filament_setting")
                        .put("ams_id", 0)
                        .put("tray_id", i)
                        .put("tray_color", hexes[i] + "FF")
                        .put("nozzle_temp_min", f.min)
                        .put("nozzle_temp_max", f.max)
                        .put("tray_type", names[i])
                        .put("setting_id", "")
                        .put("tray_info_idx", f.idx)
                    ).toString()
                    client.publish("device/$serial/request", payload.toByteArray(), 0, false)
                    Thread.sleep(400)
                }
                client.disconnect()
                client.close()
                runOnUiThread { status.text = "✅ Enviado! Confira os slots no Bambu Handy." }
            } catch (e: Exception) {
                runOnUiThread { status.text = "❌ Erro: ${e.message ?: e.javaClass.simpleName}" }
            }
        }.start()
    }
}
