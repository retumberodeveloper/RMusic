/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Cuenta de Google OPCIONAL. Sin sesión la app funciona igual; solo se bloquea la nube.
 *
 *  1. Identidad: Credential Manager ("Iniciar sesión con Google") -> nombre y correo.
 *  2. Permiso:   AuthorizationClient con el scope `drive.file` -> accessToken OAuth2 para `Authorization: Bearer`.
 *
 * `drive.file` solo da acceso a los archivos que crea la propia app (no al resto del Drive), así que es un scope
 * no sensible: no requiere la auditoría de seguridad de Google.
 */
object CloudAuth {
    const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val PREFS = "rmusic_cloud"

    var signedIn by mutableStateOf(false); private set
    var email by mutableStateOf(""); private set
    var name by mutableStateOf(""); private set

    @Volatile private var token: String? = null
    @Volatile private var tokenAt = 0L
    /** Solo para pruebas: un token fijo en lugar de pedirlo a Google Play Services. */
    @Volatile internal var testToken: String? = null

    fun init(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        email = p.getString("email", "") ?: ""
        name = p.getString("name", "") ?: ""
        signedIn = p.getBoolean("signedIn", false) && email.isNotEmpty()
    }

    sealed interface Outcome {
        data class Granted(val accessToken: String, val email: String?, val name: String?) : Outcome
        data class NeedsConsent(val sender: IntentSender) : Outcome
        data class Failed(val error: CloudError) : Outcome
    }

    private fun request() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE))).build()

    /** Paso 1: Credential Manager. Devuelve (correo, nombre) o un error claro. Necesita una Activity para su pantalla. */
    suspend fun signInWithGoogle(activity: Activity): Result<Pair<String, String>> {
        val clientId = activity.getString(R.string.google_web_client_id)
        if (clientId.isBlank() || clientId.startsWith("PEGA_")) return Result.failure(CloudException(CloudError.NotConfigured))
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(clientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()
        return try {
            val res = CredentialManager.create(activity).getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build())
            val c = res.credential
            if (c is CustomCredential && c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val g = GoogleIdTokenCredential.createFrom(c.data)
                Result.success(g.id to (g.displayName ?: ""))
            } else Result.failure(CloudException(CloudError.Other("Google devolvió un tipo de cuenta inesperado.")))
        } catch (e: GetCredentialCancellationException) { Result.failure(CloudException(CloudError.Cancelled))
        } catch (e: NoCredentialException) { Result.failure(CloudException(CloudError.NoAccount))
        } catch (e: GetCredentialException) {
            AppLog.e("Nube", "Credential Manager falló (${e.type})", e)
            val m = e.message.orEmpty()
            // Solo es "falta configurar" con el código exacto de desarrollador; el resto se muestra tal cual para poder diagnosticarlo.
            val dev = Regex("(^|[^0-9])10:").containsMatchIn(m) || m.contains("DEVELOPER_ERROR", true)
            Result.failure(CloudException(if (dev) CloudError.NotConfigured
                else CloudError.Other("Paso 1 (cuenta) falló: ${e.javaClass.simpleName}" + if (m.isNotBlank()) " · ${m.take(140)}" else "")))
        } catch (e: Exception) { AppLog.e("Nube", "inicio de sesión falló", e); Result.failure(CloudException(CloudError.Other(e.message ?: "Error"))) }
    }

    /** Paso 2: permiso de Drive. Sin pantalla si ya se concedió antes. */
    suspend fun authorize(ctx: Context): Outcome = suspendCancellableCoroutine { cont ->
        Identity.getAuthorizationClient(ctx).authorize(request())
            .addOnSuccessListener { r -> if (cont.isActive) cont.resume(toOutcome(r)) }
            .addOnFailureListener { e -> AppLog.e("Nube", "authorize falló", e); if (cont.isActive) cont.resume(Outcome.Failed(classify(e))) }
    }

    private fun toOutcome(r: AuthorizationResult): Outcome {
        val pending = r.pendingIntent
        if (r.hasResolution() && pending != null) return Outcome.NeedsConsent(pending.intentSender)
        val t = r.accessToken ?: return Outcome.Failed(CloudError.Other("Google no devolvió el permiso de Drive."))
        return Outcome.Granted(t, r.toGoogleSignInAccount()?.email, r.toGoogleSignInAccount()?.displayName)
    }

    fun finishConsent(ctx: Context, data: Intent?): Outcome = try {
        toOutcome(Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(data))
    } catch (e: Exception) { AppLog.e("Nube", "consentimiento falló", e); Outcome.Failed(classify(e)) }

    fun onGranted(ctx: Context, g: Outcome.Granted, fallbackEmail: String = "", fallbackName: String = "") {
        token = g.accessToken; tokenAt = System.currentTimeMillis()
        email = g.email ?: fallbackEmail.ifBlank { email }; name = g.name ?: fallbackName.ifBlank { name }
        signedIn = true
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("signedIn", true).putString("email", email).putString("name", name).apply()
    }

    /** Token válido. Si caducó (o Drive lo rechazó con 401) se renueva en silencio. Null si hay que volver a iniciar sesión. */
    suspend fun freshToken(ctx: Context): String? {
        testToken?.let { return it }
        val t = token
        if (t != null && System.currentTimeMillis() - tokenAt < 45 * 60_000L) return t
        val o = authorize(ctx)
        return if (o is Outcome.Granted) { token = o.accessToken; tokenAt = System.currentTimeMillis(); o.accessToken } else null
    }

    fun invalidateToken() { token = null; tokenAt = 0L }

    suspend fun signOut(ctx: Context) {
        token = null; tokenAt = 0L
        signedIn = false; email = ""; name = ""
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        CloudQueue.clearAll(ctx)
        // Olvida la cuenta en Credential Manager, con tiempo maximo: cerrar sesion nunca debe quedarse esperando a Google.
        runCatching { kotlinx.coroutines.withTimeoutOrNull(3_000) { CredentialManager.create(ctx).clearCredentialState(ClearCredentialStateRequest()) } }
    }

    private fun classify(e: Exception): CloudError {
        val m = e.message.orEmpty()
        val code = (e as? com.google.android.gms.common.api.ApiException)?.statusCode
        return when {
            code == 10 || Regex("(^|[^0-9])10:").containsMatchIn(m) || m.contains("DEVELOPER_ERROR", true) -> CloudError.NotConfigured
            code == 7 || m.contains("network", true) -> CloudError.Network("Sin conexión.")
            code == 16 || m.contains("cancel", true) -> CloudError.Cancelled
            else -> CloudError.Other("Paso 2 (permiso de Drive) falló" + (code?.let { " (código $it)" } ?: "") + if (m.isNotBlank()) " · ${m.take(140)}" else "")
        }
    }
}
