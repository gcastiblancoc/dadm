package co.edu.unal.autenticacion

import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.format.DateFormat
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.text.bold
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import co.edu.unal.autenticacion.auth.AutenticadorDelegado
import co.edu.unal.autenticacion.auth.Proveedor
import co.edu.unal.autenticacion.auth.ResultadoAuth
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.launch
import java.util.Date

/**
 * Reto 12 – Delegando la autenticación.
 *
 * La app no tiene formulario de usuario/contraseña: el usuario elige Google o GitHub, es
 * redirigido al proveedor para escribir sus credenciales allí y, al volver, se muestra si la
 * autenticación fue exitosa o fallida junto con los datos que el proveedor compartió.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var autenticador: AutenticadorDelegado

    private lateinit var tarjetaResultado: MaterialCardView
    private lateinit var iconoResultado: ImageView
    private lateinit var tituloResultado: TextView
    private lateinit var detalleResultado: TextView
    private lateinit var seccionLogin: View
    private lateinit var seccionPerfil: View
    private lateinit var cargando: View
    private lateinit var btnGoogle: MaterialButton
    private lateinit var btnGithub: MaterialButton
    private lateinit var nombre: TextView
    private lateinit var datos: TextView

    /** Último mensaje mostrado en la tarjeta (se conserva al rotar la pantalla). */
    private var ultimoExito: Boolean? = null
    private var ultimoTitulo: String = ""
    private var ultimoDetalle: String = ""

    /** Nombre de usuario en el proveedor; solo llega en el momento del login. */
    private var nombreUsuarioProveedor: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val barras = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(barras.left, barras.top, barras.right, barras.bottom)
            insets
        }
        setSupportActionBar(findViewById(R.id.toolbar))

        autenticador = AutenticadorDelegado(applicationContext)

        tarjetaResultado = findViewById(R.id.tarjetaResultado)
        iconoResultado = findViewById(R.id.iconoResultado)
        tituloResultado = findViewById(R.id.tituloResultado)
        detalleResultado = findViewById(R.id.detalleResultado)
        seccionLogin = findViewById(R.id.seccionLogin)
        seccionPerfil = findViewById(R.id.seccionPerfil)
        cargando = findViewById(R.id.cargando)
        btnGoogle = findViewById(R.id.btnGoogle)
        btnGithub = findViewById(R.id.btnGithub)
        nombre = findViewById(R.id.nombre)
        datos = findViewById(R.id.datos)

        btnGoogle.setOnClickListener { iniciar { autenticador.conGoogle(this) } }
        btnGithub.setOnClickListener { iniciar { autenticador.conGithub(this) } }
        findViewById<MaterialButton>(R.id.btnCerrarSesion).setOnClickListener { cerrarSesion() }

        savedInstanceState?.let { estado ->
            nombreUsuarioProveedor = estado.getString(K_USUARIO)
            if (estado.containsKey(K_EXITO)) {
                mostrarTarjeta(estado.getBoolean(K_EXITO), estado.getString(K_TITULO).orEmpty(),
                    estado.getString(K_DETALLE).orEmpty())
            }
        }

        actualizarPantalla()

        // ¿La Activity se recreó mientras el navegador de GitHub estaba abierto?
        lifecycleScope.launch {
            autenticador.resultadoPendiente()?.let { mostrarResultado(it) }
        }

        // Sesión que sigue vigente de una ejecución anterior (Firebase guarda el token, no la clave)
        if (savedInstanceState == null) {
            autenticador.usuarioActual?.let { usuario ->
                val proveedor = autenticador.proveedorDe(usuario)?.nombre ?: "Firebase"
                mostrarTarjeta(true, getString(R.string.sesion_iniciada),
                    getString(R.string.sesion_restaurada, proveedor))
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(K_USUARIO, nombreUsuarioProveedor)
        ultimoExito?.let {
            outState.putBoolean(K_EXITO, it)
            outState.putString(K_TITULO, ultimoTitulo)
            outState.putString(K_DETALLE, ultimoDetalle)
        }
    }

    // ------------------------------------------------------------------ Flujo

    private fun iniciar(flujo: suspend () -> ResultadoAuth) {
        ponerCargando(true)
        lifecycleScope.launch {
            val resultado = flujo()
            ponerCargando(false)
            mostrarResultado(resultado)
        }
    }

    private fun mostrarResultado(resultado: ResultadoAuth) {
        when (resultado) {
            is ResultadoAuth.Exito -> {
                nombreUsuarioProveedor = resultado.nombreUsuario
                val quien = resultado.usuario.displayName
                    ?: resultado.nombreUsuario
                    ?: resultado.usuario.email
                    ?: getString(R.string.sin_nombre)
                val detalle = getString(R.string.exito_detalle, resultado.proveedor.nombre, quien)
                mostrarTarjeta(true, getString(R.string.exito_titulo), detalle)
                dialogo(getString(R.string.exito_titulo), detalle, R.drawable.ic_ok)
            }

            is ResultadoAuth.Fallo -> {
                mostrarTarjeta(false, getString(R.string.fallo_titulo), resultado.mensaje)
                dialogo(getString(R.string.fallo_titulo), resultado.mensaje, R.drawable.ic_error)
            }
        }
        actualizarPantalla()
    }

    private fun cerrarSesion() {
        lifecycleScope.launch {
            autenticador.cerrarSesion()
            nombreUsuarioProveedor = null
            tarjetaResultado.isVisible = false
            ultimoExito = null
            actualizarPantalla()
            Snackbar.make(findViewById(R.id.main), R.string.sesion_cerrada, Snackbar.LENGTH_SHORT).show()
        }
    }

    // ------------------------------------------------------------------ UI

    private fun actualizarPantalla() {
        val usuario = autenticador.usuarioActual
        seccionLogin.isVisible = usuario == null
        seccionPerfil.isVisible = usuario != null
        if (usuario != null) pintarPerfil(usuario)
    }

    private fun pintarPerfil(usuario: FirebaseUser) {
        val proveedor: Proveedor? = autenticador.proveedorDe(usuario)
        // Datos que el proveedor compartió (no hay contraseña en ningún lado)
        val datoProveedor = usuario.providerData.firstOrNull { it.providerId == proveedor?.providerId }

        nombre.text = usuario.displayName ?: datoProveedor?.displayName
            ?: nombreUsuarioProveedor ?: getString(R.string.sin_nombre)

        val correo = usuario.email ?: datoProveedor?.email ?: getString(R.string.sin_correo)
        val ultimo = usuario.metadata?.lastSignInTimestamp?.let {
            DateFormat.getMediumDateFormat(this).format(Date(it)) + " " +
                DateFormat.getTimeFormat(this).format(Date(it))
        } ?: "—"

        datos.text = SpannableStringBuilder().apply {
            fila(R.string.campo_proveedor, proveedor?.nombre ?: "—")
            nombreUsuarioProveedor?.let { fila(R.string.campo_usuario, it) }
            fila(R.string.campo_correo, correo)
            fila(R.string.campo_verificado, getString(if (usuario.isEmailVerified) R.string.si else R.string.no))
            fila(R.string.campo_ultimo, ultimo)
            fila(R.string.campo_uid, usuario.uid, ultima = true)
        }
    }

    private fun SpannableStringBuilder.fila(etiqueta: Int, valor: String, ultima: Boolean = false) {
        bold { append(getString(etiqueta)).append(": ") }
        append(valor)
        if (!ultima) append("\n")
    }

    private fun mostrarTarjeta(exito: Boolean, titulo: String, detalle: String) {
        ultimoExito = exito
        ultimoTitulo = titulo
        ultimoDetalle = detalle

        val color = ContextCompat.getColor(this, if (exito) R.color.exito else R.color.fallo)
        val fondo = ContextCompat.getColor(this, if (exito) R.color.exito_fondo else R.color.fallo_fondo)
        tarjetaResultado.setCardBackgroundColor(fondo)
        tarjetaResultado.strokeColor = color
        iconoResultado.setImageResource(if (exito) R.drawable.ic_ok else R.drawable.ic_error)
        iconoResultado.setColorFilter(color)
        tituloResultado.setTextColor(color)
        tituloResultado.text = titulo
        detalleResultado.text = detalle
        tarjetaResultado.isVisible = true
    }

    private fun dialogo(titulo: String, mensaje: String, icono: Int) {
        val dibujo = ContextCompat.getDrawable(this, icono)?.mutate()?.apply {
            setTint(ContextCompat.getColor(this@MainActivity,
                if (icono == R.drawable.ic_ok) R.color.exito else R.color.fallo))
        }
        MaterialAlertDialogBuilder(this)
            .setIcon(dibujo)
            .setTitle(titulo)
            .setMessage(mensaje)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun ponerCargando(activo: Boolean) {
        cargando.isVisible = activo
        btnGoogle.isEnabled = !activo
        btnGithub.isEnabled = !activo
    }

    private companion object {
        const val K_EXITO = "exito"
        const val K_TITULO = "titulo"
        const val K_DETALLE = "detalle"
        const val K_USUARIO = "usuario_proveedor"
    }
}
