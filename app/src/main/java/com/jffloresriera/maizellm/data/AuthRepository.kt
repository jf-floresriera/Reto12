package com.jffloresriera.maizellm.data

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import kotlinx.coroutines.tasks.await

/** Proveedores de identidad soportados. `id` es el identificador que usa Firebase. */
enum class Proveedor(val id: String, val nombre: String) {
    GITHUB("github.com", "GitHub"),
    GOOGLE("google.com", "Google"),
}

/** Datos públicos del perfil que se guardan en Firestore. Nunca hay contraseña aquí. */
data class PerfilUsuario(
    val uid: String,
    val proveedor: Proveedor,
    /** Nombre de usuario de GitHub (p. ej. jf-floresriera). Solo existe para GitHub. */
    val githubUsuario: String?,
    val nombre: String?,
    val email: String?,
    val fotoUrl: String?,
)

/** El google-services.json no trae el cliente web de Google: falta activar Google en Firebase. */
class GoogleNoConfiguradoException :
    IllegalStateException("Google no está activado en Firebase para esta versión de la app.")

/**
 * Autenticación delegada en GitHub o Google a través de Firebase Authentication.
 * La app nunca recibe ni guarda contraseñas: las credenciales se escriben en la página
 * de GitHub o en la ventana de cuentas de Google, y la app solo recibe el resultado
 * (un usuario de Firebase con su uid y su perfil público).
 *
 * - GitHub: se abre una pestaña del navegador (Custom Tab) con el inicio de sesión de
 *   GitHub. El client secret de la OAuth App vive en Firebase, no en el APK.
 * - Google: se usa Credential Manager de Android, que muestra la ventana de Google para
 *   elegir la cuenta; Google entrega un token de identidad que Firebase verifica.
 *
 * La sesión queda guardada en el teléfono: después del primer inicio de sesión,
 * `usuarioActual` está disponible aunque no haya Internet.
 */
class AuthRepository(private val auth: FirebaseAuth = FirebaseAuth.getInstance()) {

    val usuarioActual: FirebaseUser? get() = auth.currentUser

    /** Si Android destruyó la Activity mientras el navegador estaba abierto (GitHub), el resultado queda pendiente aquí. */
    suspend fun resultadoPendiente(): PerfilUsuario? =
        auth.pendingAuthResult?.await()?.let { aPerfil(it, Proveedor.GITHUB) }

    suspend fun iniciarSesionConGitHub(activity: Activity): PerfilUsuario {
        val proveedor = OAuthProvider.newBuilder(Proveedor.GITHUB.id)
            // read:user para el nombre de usuario y user:email para el correo aunque sea privado.
            .setScopes(listOf("read:user", "user:email"))
            .build()
        val resultado = auth.startActivityForSignInWithProvider(activity, proveedor).await()
        return aPerfil(resultado, Proveedor.GITHUB)
    }

    suspend fun iniciarSesionConGoogle(activity: Activity): PerfilUsuario {
        val opcion = GetSignInWithGoogleOption.Builder(idClienteWeb(activity)).build()
        val solicitud = GetCredentialRequest.Builder().addCredentialOption(opcion).build()
        val credencial = CredentialManager.create(activity).getCredential(activity, solicitud).credential
        if (credencial !is CustomCredential ||
            credencial.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            error("Google devolvió un tipo de credencial inesperado")
        }
        val tokenGoogle = GoogleIdTokenCredential.createFrom(credencial.data).idToken
        val resultado = auth.signInWithCredential(GoogleAuthProvider.getCredential(tokenGoogle, null)).await()
        return aPerfil(resultado, Proveedor.GOOGLE)
    }

    fun cerrarSesion() = auth.signOut()

    /**
     * El plugin de Google Services genera el recurso `default_web_client_id` a partir de
     * google-services.json solo cuando Google está activado en Firebase. Se busca por nombre
     * (y no con R.string) para que la app compile igual si todavía no está activado.
     */
    private fun idClienteWeb(context: Context): String {
        val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (id == 0) throw GoogleNoConfiguradoException()
        return context.getString(id)
    }

    private fun aPerfil(resultado: AuthResult, proveedor: Proveedor): PerfilUsuario {
        val usuario = resultado.user ?: error("${proveedor.nombre} no devolvió un usuario")
        return PerfilUsuario(
            uid = usuario.uid,
            proveedor = proveedor,
            // El "login" de GitHub solo llega en el momento del inicio de sesión.
            githubUsuario = if (proveedor == Proveedor.GITHUB) resultado.additionalUserInfo?.username else null,
            nombre = usuario.displayName,
            email = usuario.email,
            fotoUrl = usuario.photoUrl?.toString(),
        )
    }
}
