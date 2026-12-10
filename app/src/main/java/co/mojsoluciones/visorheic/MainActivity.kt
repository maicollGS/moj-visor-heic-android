package co.mojsoluciones.visorheic

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

class MainActivity : Activity() {

    companion object {
        private const val PEDIR_FOTOS = 10
        private const val LADO_MAXIMO_VISTA = 4096
        private const val CALIDAD_JPG = 92
        private const val CARPETA = "MOJ Visor HEIC"
    }

    private lateinit var visor: VisorZoom
    private lateinit var titulo: TextView
    private lateinit var info: TextView
    private lateinit var vacio: TextView
    private lateinit var cargando: ProgressBar

    private val fotos = mutableListOf<Uri>()
    private var indice = -1
    private var rotacion = 0
    private var bitmapActual: Bitmap? = null
    private var tarea = 0   // para ignorar cargas viejas

    private val hilo = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        visor = findViewById(R.id.visor)
        titulo = findViewById(R.id.titulo)
        info = findViewById(R.id.info)
        vacio = findViewById(R.id.vacio)
        cargando = findViewById(R.id.cargando)

        visor.alDeslizar = { sig -> if (sig) siguiente() else anterior() }
        findViewById<Button>(R.id.btnAbrir).setOnClickListener { elegirFotos() }
        findViewById<Button>(R.id.btnAnterior).setOnClickListener { anterior() }
        findViewById<Button>(R.id.btnSiguiente).setOnClickListener { siguiente() }
        findViewById<Button>(R.id.btnRotar).setOnClickListener { rotar() }
        findViewById<Button>(R.id.btnGuardar).setOnClickListener { guardarActual() }
        findViewById<Button>(R.id.btnTodas).setOnClickListener { convertirTodas() }
        findViewById<Button>(R.id.btnCompartir).setOnClickListener { compartirActual() }

        recibirIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        recibirIntent(intent)
    }

    // ---------------- Abrir ----------------

    private fun recibirIntent(i: Intent?) {
        if (i == null) return
        val uris = mutableListOf<Uri>()
        when (i.action) {
            Intent.ACTION_VIEW -> i.data?.let { uris.add(it) }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
            }
        }
        if (uris.isNotEmpty()) cargarLista(uris)
    }

    private fun elegirFotos() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/heic", "image/heif", "image/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, PEDIR_FOTOS)
        } catch (e: Exception) {
            aviso("No se encontró un selector de archivos")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PEDIR_FOTOS || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        val clip = data.clipData
        if (clip != null) for (n in 0 until clip.itemCount) uris.add(clip.getItemAt(n).uri)
        else data.data?.let { uris.add(it) }
        uris.forEach {
            try {
                contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
        }
        if (uris.isNotEmpty()) cargarLista(uris)
    }

    private fun cargarLista(uris: List<Uri>) {
        fotos.clear()
        fotos.addAll(uris)
        mostrar(0)
    }

    private fun anterior() { if (fotos.isNotEmpty()) mostrar((indice - 1 + fotos.size) % fotos.size) }
    private fun siguiente() { if (fotos.isNotEmpty()) mostrar((indice + 1) % fotos.size) }

    private fun mostrar(i: Int) {
        indice = i
        rotacion = 0
        val uri = fotos[i]
        val id = ++tarea
        cargando.visibility = View.VISIBLE
        vacio.visibility = View.GONE
        titulo.text = nombreDe(uri)
        hilo.execute {
            try {
                var ancho = 0
                var alto = 0
                val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { dec, inf, _ ->
                    ancho = inf.size.width
                    alto = inf.size.height
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val lado = max(ancho, alto)
                    if (lado > LADO_MAXIMO_VISTA) {
                        val f = LADO_MAXIMO_VISTA.toFloat() / lado
                        dec.setTargetSize((ancho * f).toInt(), (alto * f).toInt())
                    }
                }
                val texto = textoInfo(uri, ancho, alto)
                ui.post {
                    if (id != tarea) return@post
                    bitmapActual = bmp
                    visor.setImageBitmap(bmp)
                    info.text = texto
                    cargando.visibility = View.GONE
                }
            } catch (e: Throwable) {
                ui.post {
                    if (id != tarea) return@post
                    cargando.visibility = View.GONE
                    bitmapActual = null
                    visor.setImageDrawable(null)
                    vacio.visibility = View.VISIBLE
                    vacio.text = "No se pudo abrir esta imagen.\n${e.message ?: e.javaClass.simpleName}"
                    info.text = ""
                }
            }
        }
    }

    private fun rotar() {
        val b = bitmapActual ?: return
        rotacion = (rotacion + 90) % 360
        val m = Matrix().apply { postRotate(90f) }
        val r = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        bitmapActual = r
        visor.setImageBitmap(r)
    }

    // ---------------- Info ----------------

    private fun nombreDe(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        } catch (_: Exception) { }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "imagen"
    }

    private fun pesoDe(uri: Uri): Long {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
            }
        } catch (_: Exception) { }
        return -1
    }

    private fun textoInfo(uri: Uri, ancho: Int, alto: Int): String {
        val partes = mutableListOf("${indice + 1}/${fotos.size}", "$ancho×$alto px")
        val peso = pesoDe(uri)
        if (peso > 0) partes.add(Formatter.formatShortFileSize(this, peso))
        try {
            contentResolver.openInputStream(uri)?.use { s ->
                val ex = ExifInterface(s)
                (ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: ex.getAttribute(ExifInterface.TAG_DATETIME))?.let { partes.add("📅 $it") }
                val modelo = ex.getAttribute(ExifInterface.TAG_MODEL)
                if (!modelo.isNullOrBlank()) {
                    val marca = ex.getAttribute(ExifInterface.TAG_MAKE) ?: ""
                    partes.add("📷 ${if (modelo.startsWith(marca)) modelo else "$marca $modelo".trim()}")
                }
            }
        } catch (_: Exception) { }
        return partes.joinToString("   •   ")
    }

    // ---------------- Convertir / guardar ----------------

    /** Decodifica a resolución completa (con respaldo si falta memoria) y aplica la rotación. */
    private fun decodificarCompleta(uri: Uri, giro: Int): Bitmap {
        fun decodificar(limite: Int?): Bitmap =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { dec, inf, _ ->
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                if (limite != null) {
                    val lado = max(inf.size.width, inf.size.height)
                    if (lado > limite) {
                        val f = limite.toFloat() / lado
                        dec.setTargetSize((inf.size.width * f).toInt(), (inf.size.height * f).toInt())
                    }
                }
            }
        var bmp = try { decodificar(null) } catch (e: OutOfMemoryError) { decodificar(6000) }
        if (giro != 0) {
            val m = Matrix().apply { postRotate(giro.toFloat()) }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }
        return bmp
    }

    private fun nombreJpg(uri: Uri) = nombreDe(uri).substringBeforeLast('.') + ".jpg"

    /** Guarda en Imágenes/MOJ Visor HEIC y copia fecha, cámara y GPS. */
    private fun guardarEnGaleria(uri: Uri, giro: Int): String {
        val nombre = nombreJpg(uri)
        val valores = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, nombre)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$CARPETA")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val destino = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, valores)
            ?: throw IllegalStateException("No se pudo crear el archivo")
        try {
            val bmp = decodificarCompleta(uri, giro)
            contentResolver.openOutputStream(destino)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, CALIDAD_JPG, it) }
            bmp.recycle()
            copiarExif(uri, destino)
            valores.clear()
            valores.put(MediaStore.Images.Media.IS_PENDING, 0)
            contentResolver.update(destino, valores, null, null)
        } catch (e: Throwable) {
            contentResolver.delete(destino, null, null)
            throw e
        }
        return nombre
    }

    private val etiquetasExif = arrayOf(
        ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_FOCAL_LENGTH,
    )

    private fun copiarExif(origen: Uri, destino: Uri) {
        try {
            val valores = HashMap<String, String>()
            contentResolver.openInputStream(origen)?.use { s ->
                val ex = ExifInterface(s)
                for (t in etiquetasExif) ex.getAttribute(t)?.let { valores[t] = it }
            }
            if (valores.isEmpty()) return
            contentResolver.openFileDescriptor(destino, "rw")?.use { pfd ->
                val ex = ExifInterface(pfd.fileDescriptor)
                for ((t, v) in valores) ex.setAttribute(t, v)
                ex.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                ex.saveAttributes()
            }
        } catch (_: Exception) {
            // Los metadatos son opcionales; la imagen ya quedó guardada.
        }
    }

    private fun guardarActual() {
        if (indice < 0 || bitmapActual == null) return aviso("Primero abre una foto")
        val uri = fotos[indice]
        val giro = rotacion
        cargando.visibility = View.VISIBLE
        hilo.execute {
            val msg = try {
                "Guardado en Imágenes/$CARPETA: ${guardarEnGaleria(uri, giro)}"
            } catch (e: Throwable) {
                "Error al guardar: ${e.message ?: e.javaClass.simpleName}"
            }
            ui.post { cargando.visibility = View.GONE; aviso(msg) }
        }
    }

    private fun convertirTodas() {
        if (fotos.isEmpty()) return aviso("Primero abre una o varias fotos")
        AlertDialog.Builder(this)
            .setTitle("Convertir a JPG")
            .setMessage("Se convertirán ${fotos.size} foto(s) a JPG en Imágenes/$CARPETA.\nLos originales no se modifican.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Convertir") { _, _ -> ejecutarConversion(fotos.toList()) }
            .show()
    }

    private fun ejecutarConversion(lista: List<Uri>) {
        val progreso = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = lista.size
            setPadding(48, 32, 48, 16)
        }
        val dialogo = AlertDialog.Builder(this)
            .setTitle("Convirtiendo…")
            .setView(progreso)
            .setCancelable(false)
            .show()
        hilo.execute {
            var ok = 0
            val errores = mutableListOf<String>()
            lista.forEachIndexed { n, uri ->
                try {
                    guardarEnGaleria(uri, 0)
                    ok++
                } catch (e: Throwable) {
                    errores.add("${nombreDe(uri)}: ${e.message ?: e.javaClass.simpleName}")
                }
                ui.post {
                    progreso.progress = n + 1
                    dialogo.setTitle("Convirtiendo ${n + 1}/${lista.size}…")
                }
            }
            ui.post {
                dialogo.dismiss()
                var texto = "Convertidas: $ok\nCarpeta: Imágenes/$CARPETA"
                if (errores.isNotEmpty()) texto += "\n\nCon error (${errores.size}):\n" + errores.take(8).joinToString("\n")
                AlertDialog.Builder(this).setTitle("Listo").setMessage(texto).setPositiveButton("OK", null).show()
            }
        }
    }

    private fun compartirActual() {
        if (indice < 0 || bitmapActual == null) return aviso("Primero abre una foto")
        val uri = fotos[indice]
        val giro = rotacion
        cargando.visibility = View.VISIBLE
        hilo.execute {
            try {
                val carpeta = File(cacheDir, "compartir").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val archivo = File(carpeta, nombreJpg(uri))
                val bmp = decodificarCompleta(uri, giro)
                archivo.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, CALIDAD_JPG, it) }
                bmp.recycle()
                val compartido = FileProvider.getUriForFile(this, "$packageName.archivos", archivo)
                ui.post {
                    cargando.visibility = View.GONE
                    val envio = Intent(Intent.ACTION_SEND).apply {
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, compartido)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(envio, "Compartir como JPG"))
                }
            } catch (e: Throwable) {
                ui.post { cargando.visibility = View.GONE; aviso("No se pudo compartir: ${e.message}") }
            }
        }
    }

    private fun aviso(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        super.onDestroy()
        hilo.shutdownNow()
    }
}
