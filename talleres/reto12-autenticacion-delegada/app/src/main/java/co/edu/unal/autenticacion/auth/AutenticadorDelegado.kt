package co.edu.unal.autenticacion.auth

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import co.edu.unal.autenticacion.R
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** Proveedores externos a los que la app delega la autenticación. */
enum class Proveedor(val nombre: String, val providerId: String) {
    GOOGLE("Google", GoogleAuthProvider.PROVIDER_ID), // "google.com"
    GITHUB("GitHub", "github.com");

    companion object {
        fun deProviderId(id: String?): Proveedor? = entries.firstOrNull { it.providerId == id }
    }
}

sealed interface ResultadoAuth {
    val proveedor: Proveedor

    data class Exito(
        override val proveedor: Proveedor,
        val usuario: FirebaseUser,
        /** Nombre de usuario en el proveedor (p. ej. el login de GitHub), si lo envía. */
        val nombreUsuario: String?,
        val esNuevo: Boolean,
    ) : ResultadoAuth

    data class Fallo(override val proveedor: Proveedor, val mensaje: String) : ResultadoAuth
}

/**
 * Delega la autenticación en terceros usando Firebase Authentication como intermediario.
 *
 * La app NUNCA ve ni guarda contraseñas: las credenciales se escriben en la pantalla del
 * proveedor (Google o GitHub), que devuelve un token. Firebase valida ese token y crea/recupera
 * el usuario. Lo único que queda en el dispositivo es la sesión (tokens) que gestiona el SDK.
 */
class AutenticadorDelegado(private val context: Context) {

    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
    private val credentialManager = CredentialManager.create(context)

    val usuarioActual: FirebaseUser? get() = auth.currentUser

    /** Proveedor con el que se autenticó el usuario actual (ignora la entrada "firebase"). */
    fun proveedorDe(usuario: FirebaseUser): Proveedor? =
        usuario.providerData.firstNotNullOfOrNull { Proveedor.deProviderId(it.providerId) }

    // ---------------------------------------------------------------- GitHub (OAuth 2.0)

    /**
     * Abre la página de login de GitHub en una Custom Tab (navegador). Allí el usuario escribe
     * usuario/contraseña (y 2FA si lo tiene) y autoriza la app; GitHub redirige a Firebase con un
     * código OAuth, Firebase lo canjea por un token y vuelve a la app.
     */
    suspend fun conGithub(activity: Activity): ResultadoAuth {
        val proveedor = OAuthProvider.newBuilder(Proveedor.GITHUB.providerId)
            .setScopes(listOf("read:user", "user:email"))
            .build()
        return ejecutar(Proveedor.GITHUB) {
            auth.startActivityForSignInWithProvider(activity, proveedor).await()
        }
    }

    /**
     * Si Android destruyó la Activity mientras el navegador estaba abierto, el resultado queda
     * "pendiente" y se recupera aquí al recrearla.
     */
    suspend fun resultadoPendiente(): ResultadoAuth? {
        val pendiente: Task<AuthResult> = auth.pendingAuthResult ?: return null
        return ejecutar(Proveedor.GITHUB) { pendiente.await() }
    }

    // ---------------------------------------------------------------- Google (OpenID Connect)

    /**
     * Muestra el flujo "Sign in with Google" del sistema (Credential Manager). Google pide elegir
     * la cuenta / iniciar sesión y entrega un ID token firmado, que se intercambia en Firebase.
     */
    suspend fun conGoogle(activity: Activity): ResultadoAuth {
        val clientId = webClientId()
            ?: return ResultadoAuth.Fallo(Proveedor.GOOGLE, context.getString(R.string.err_sin_client_id))

        val opcion = GetSignInWithGoogleOption.Builder(clientId).build()
        val solicitud = GetCredentialRequest.Builder().addCredentialOption(opcion).build()

        return ejecutar(Proveedor.GOOGLE) {
            val credencial = credentialManager.getCredential(activity, solicitud).credential
            if (credencial !is CustomCredential ||
                credencial.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                error("Google devolvió un tipo de credencial inesperado (${credencial.type})")
            }
            val idToken = GoogleIdTokenCredential.createFrom(credencial.data).idToken
            auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
        }
    }

    /**
     * `default_web_client_id` lo genera el plugin google-services a partir de google-services.json
     * solo cuando Google está habilitado en Firebase. Se busca por nombre para que el proyecto
     * compile aunque aún no esté configurado (en ese caso se muestra un mensaje de ayuda).
     */
    @SuppressLint("DiscouragedApi")
    private fun webClientId(): String? {
        val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        return if (id == 0) null else context.getString(id).takeIf { it.isNotBlank() }
    }

    // ---------------------------------------------------------------- Cerrar sesión

    suspend fun cerrarSesion() {
        auth.signOut()
        // Olvida la cuenta de Google elegida para que la próxima vez vuelva a preguntar
        runCatching { credentialManager.clearCredentialState(ClearCredentialStateRequest()) }
    }

    // ---------------------------------------------------------------- Utilidades

    private suspend fun ejecutar(proveedor: Proveedor, bloque: suspend () -> AuthResult): ResultadoAuth =
        try {
            val resultado = bloque()
            val usuario = resultado.user ?: error("El proveedor no devolvió un usuario")
            ResultadoAuth.Exito(
                proveedor = proveedor,
                usuario = usuario,
                nombreUsuario = resultado.additionalUserInfo?.username,
                esNuevo = resultado.additionalUserInfo?.isNewUser == true,
            )
        } catch (e: CancellationException) {
            throw e // la corrutina se canceló (p. ej. se cerró la Activity): no es un fallo de login
        } catch (e: Exception) {
            ResultadoAuth.Fallo(proveedor, mensajeDeError(e, proveedor))
        }

    private fun mensajeDeError(e: Exception, proveedor: Proveedor): String = when {
        e is GetCredentialCancellationException ||
            (e is FirebaseAuthException && e.errorCode == "ERROR_WEB_CONTEXT_CANCELED") ->
            context.getString(R.string.err_cancelado, proveedor.nombre)

        e is NoCredentialException -> context.getString(R.string.err_sin_cuentas)
        e is FirebaseNetworkException -> context.getString(R.string.err_red)
        e is FirebaseAuthUserCollisionException -> context.getString(R.string.err_cuenta_existe)
        e is GetCredentialException ->
            context.getString(R.string.err_generico, proveedor.nombre, e.errorMessage ?: e.type)

        else -> context.getString(
            R.string.err_generico, proveedor.nombre, e.localizedMessage ?: e.javaClass.simpleName
        )
    }
}
