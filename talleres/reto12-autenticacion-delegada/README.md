# Reto 12 – Delegando la Autenticación

App Android (Kotlin) que **no maneja contraseñas**: delega el inicio de sesión en un proveedor
externo usando **Firebase Authentication** como intermediario. Proveedores soportados:

| Proveedor | Protocolo | Cómo se redirige |
|---|---|---|
| **Google** | OpenID Connect (ID token) | Hoja del sistema «Sign in with Google» (Credential Manager), donde Google pide la cuenta o la contraseña |
| **GitHub** | OAuth 2.0 | Se abre `github.com/login` en una Custom Tab (navegador); el usuario escribe usuario/contraseña (y 2FA) y autoriza la app |

Al volver del proveedor la app muestra un **diálogo y una tarjeta** con «Autenticación exitosa»
(en verde) o «Autenticación fallida» (en rojo, con el motivo), y en caso de éxito los datos que
compartió el proveedor: nombre, usuario de GitHub, correo, si está verificado, fecha del último
inicio y el UID de Firebase. Hay un botón para **cerrar sesión**.

## Cómo cumple el enunciado

- **Proveedor externo:** Google y GitHub, a través de Firebase Authentication.
- **No almacena contraseñas:** no hay campos de usuario/clave en la app. Las credenciales se
  escriben en la página del proveedor; la app solo recibe un *token* firmado. Lo único que queda en
  el dispositivo es la sesión (tokens de Firebase), que el SDK guarda para no pedir login cada vez.
- **Redirección al tercero:** GitHub abre su página de login en el navegador; Google muestra su
  propia interfaz de selección de cuenta / inicio de sesión.
- **Mensaje de éxito o fallo:** diálogo + tarjeta de color con el resultado. Casos de fallo que se
  distinguen: el usuario canceló, no hay cuentas de Google en el equipo, sin internet, el correo ya
  existe con otro proveedor, falta configurar Google, o cualquier error que devuelva el proveedor.

## Flujo

```
App ──► [Google / GitHub]  ← aquí el usuario escribe sus credenciales
             │  token (ID token de Google / código OAuth de GitHub)
             ▼
     Firebase Authentication  ← valida el token y crea/recupera el usuario
             │  FirebaseUser + sesión
             ▼
App: «Autenticación exitosa» / «Autenticación fallida»
```

## Estructura

```
app/src/main/java/co/edu/unal/autenticacion/
├── MainActivity.kt              # UI: botones, tarjeta de resultado, diálogo y perfil
└── auth/AutenticadorDelegado.kt # Flujos de Google y GitHub, cierre de sesión y mapeo de errores
```

- **GitHub:** `OAuthProvider.newBuilder("github.com")` + `startActivityForSignInWithProvider()`.
  Si Android destruye la Activity mientras el navegador está abierto, el resultado se recupera con
  `pendingAuthResult` al volver.
- **Google:** `GetSignInWithGoogleOption` (Credential Manager) → `GoogleIdTokenCredential` →
  `GoogleAuthProvider.getCredential(idToken)` → `signInWithCredential()`.
- **Cerrar sesión:** `FirebaseAuth.signOut()` + `clearCredentialState()` para que Google vuelva a
  preguntar la cuenta.

## Configuración para compilar (una sola vez)

`app/google-services.json` **no está en el repositorio** (está en `.gitignore`); cada quien
descarga el suyo desde Firebase. Sin ese archivo el proyecto no compila.

### 1. Proyecto y app en Firebase

1. Entra a <https://console.firebase.google.com> y crea un proyecto (o reutiliza el del Reto 7).
2. **Agregar app → Android** con el paquete `co.edu.unal.autenticacion`.
3. Agrega la **huella SHA‑1** del certificado de depuración (Google la exige). Para obtenerla:
   - En Android Studio: panel **Gradle → app → Tasks → android → signingReport**, o en la terminal
     `./gradlew signingReport` (Windows: `gradlew signingReport`) y copia el `SHA1` de la variante
     `debug`.
   - Alternativa: `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android`
4. Descarga `google-services.json` y cópialo en **`app/`** (junto a `app/build.gradle.kts`).
   *Hazlo después del paso 2 de abajo*, para que traiga el `client_id` web de Google.

### 2. Habilitar los proveedores

En **Authentication → Sign-in method**:

- **Google:** Habilitar, elegir el correo de asistencia y Guardar.
  Luego vuelve a descargar `google-services.json` (ahora incluye `default_web_client_id`).
- **GitHub:** Habilitar. Firebase muestra una **URL de callback** parecida a
  `https://TU-PROYECTO.firebaseapp.com/__/auth/handler`; cópiala y:
  1. En GitHub ve a **Settings → Developer settings → OAuth Apps → New OAuth App**.
  2. *Application name:* `DADM Reto 12` · *Homepage URL:* `https://TU-PROYECTO.firebaseapp.com`
     · *Authorization callback URL:* la URL que copiaste.
  3. **Register application**, luego **Generate a new client secret**.
  4. Pega el **Client ID** y el **Client secret** en Firebase y guarda.

> El *client secret* de GitHub queda solo en Firebase (en el servidor), nunca en la app.

> Si usas el **mismo correo** en Google y en GitHub, Firebase por defecto responde «ya existe una
> cuenta con ese correo» (la app lo muestra como fallo). Para permitir ambas, en
> **Authentication → Settings → User account linking** elige *Create multiple accounts for each
> identity provider*.

### 3. Abrir y ejecutar

1. En Android Studio: **File → Open** → `talleres/reto12-autenticacion-delegada` y espera el
   *Gradle Sync* (AGP 9.3, Gradle 9.5, JDK 25 por toolchain, igual que los retos anteriores).
2. Ejecuta en un **dispositivo real** o un **emulador con Google Play** (imagen «Google Play», no
   «Google APIs» a secas) con una cuenta de Google agregada.
3. Probar:
   - **Éxito:** «Continuar con GitHub» → login en github.com → *Authorize* → tarjeta verde.
     «Continuar con Google» → elegir cuenta → tarjeta verde.
   - **Fallo:** cerrar la pestaña de GitHub o pulsar atrás en la hoja de Google (cancelado),
     pulsar *Cancel* en la autorización de GitHub, o activar el modo avión.

## Requisitos técnicos

- `minSdk 24`, `targetSdk/compileSdk 37`
- Firebase BoM 33.10.0 (`firebase-auth`), `androidx.credentials` 1.5.0,
  `googleid` 1.1.1, `kotlinx-coroutines-play-services` 1.10.2
- Plugin `com.google.gms.google-services` 4.5.0
