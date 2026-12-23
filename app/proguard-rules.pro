# Add project specific ProGuard rules here.
#   Reglas de protección para que el optimizador no borre clases o métodos
#   si algún día activas minifyEnabled true.
# By default, the flags in this file are appended to flags specified
# in C:\tools\adt-bundle-windows-x86_64-20131030\sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Mientras tengas minifyEnabled false en tu app/build.gradle, este archivo no hace nada. Pero
# si algún día activas minifyEnabled true para reducir el tamaño del APK o proteger tu código 
# contra ingeniería inversa, el optimizador renombrará tus clases a a.class, b.class, etc. 
# Este archivo sirve para poner excepciones

# ============================================================================
# REGLAS DE PROGUARD / R8 (OFUSCACIÓN Y OPTIMIZACIÓN)
# Nota: Si quieres activar alguna regla comentada con '#', simplemente borra
# el '#' inicial. Los bloques siguientes son plantillas de ejemplo; debes
# adaptarlos a las clases reales de tu proyecto.
# ============================================================================

# ==============================
# 1. SUPRESIÓN DE ADVERTENCIAS (Reduce el ruido en el log de compilación) --- ACTIVADO POR DEFECTO
# ==============================
-dontnote **                           # Ignora todas las notas informativas ("note")
-dontwarn **                           # Ignora todas las advertencias ("warning")
# Cuándo se usa:
# - Cuando una librería de terceros lanza avisos de compatibilidad que no afectan en ejecución.
# - Cuando sabes con seguridad que ciertas advertencias se pueden ignorar.

# ==============================
# 2. DICCIONARIO DE OFUSCACIÓN (Aumenta la dificultad de ingeniería inversa)
# Por defecto usa 'ConfusionDictionary.txt' si existe en la carpeta app/.
# ==============================
# Requiere crear un archivo de texto (ej. ConfusionDictionary.txt) con una palabra por línea.
# En lugar de renombrar clases a a, b, c, usará las palabras de tu lista:
-packageobfuscationdictionary ConfusionDictionary.txt  # Diccionario para nombres de paquetes
-classobfuscationdictionary ConfusionDictionary.txt    # Diccionario para nombres de clases
-obfuscationdictionary ConfusionDictionary.txt         # Diccionario para métodos y variables
# Ejemplo de contenido para ConfusionDictionary.txt:
# a
# b
# myApp
# secure
# alpha

# ==============================
# 3. CONFIGURACIÓN BÁSICA DEL OPTIMIZADOR
# ==============================
#-optimizationpasses 5                  # Número de pasadas de optimización (por defecto es 1)
#-dontusemixedcaseclassnames            # Evita mezclar mayúsculas y minúsculas en nombres (evita conflictos en Windows)
#-dontskipnonpubliclibraryclasses       # No omitir clases no públicas de las librerías
#-dontpreverify                         # Android no necesita pre-verificación (usa formato DEX, no JVM estándar)
#-verbose                               # Muestra un registro detallado de todo lo que hace ProGuard

# ==============================
# 4. PROTECCIÓN DE COMPONENTES CLAVE DE ANDROID (Evita cierres forzosos)
# Nota: El sistema Android busca estas clases por su nombre exacto desde el AndroidManifest.xml.
# ==============================
#-keep public class * extends android.app.Activity
#-keep public class * extends android.app.Application
#-keep public class * extends android.app.Service
#-keep public class * extends android.content.BroadcastReceiver
#-keep public class * extends android.content.ContentProvider

# ==============================
# 5. PROTECCIÓN DE SERIALIZACIÓN (Guardar/enviar objetos Java)
# Evita que se renombren los métodos internos que Java usa para reconstruir objetos serializados.
# ==============================
#-keepclassmembers class * implements java.io.Serializable {
#    static final long serialVersionUID;
#    private static final java.io.ObjectStreamField[] serialPersistentFields;
#    private void writeObject(java.io.ObjectOutputStream);
#    private void readObject(java.io.ObjectInputStream);
#    java.lang.Object writeReplace();
#    java.lang.Object readResolve();
#}

# ==============================
# 6. PROTECCIÓN DE REFLEXIÓN Y PUENTES JAVASCRIPT
# Si llamas a métodos Java por su nombre en texto (reflexión) o desde una web en un WebView,
# debes protegerlos para que no cambien de nombre al compilar.
# ==============================
#-keepclassmembers class ** {
#    @android.webkit.JavascriptInterface <methods>;  # Protege métodos llamados desde JavaScript en WebView
#    public *;                                      # Protege TODOS los métodos públicos (usar con precaución, reduce la optimización)
#}

# ==============================
# 7. REGLAS ESPECÍFICAS PARA LIBRERÍAS EXTERNAS
# ==============================
# Gson (Conversión JSON <-> Objetos Java)
#-keepattributes Signature
#-keep class sun.misc.Unsafe { *; }
#-keep class com.google.gson.stream.** { *; }

# Retrofit (Peticiones HTTP / API REST)
#-keep class retrofit2.** { *; }
#-dontwarn retrofit2.**

# OkHttp (Cliente de red)
#-keep class okhttp3.** { *; }
#-keep interface okhttp3.** { *; }
#-dontwarn okhttp3.**

# ==============================
# 8. AYUDA PARA DEPURACIÓN (Se recomienda comentar/quitar al publicar la versión final)
# Permiten que, si la app falla, el registro de errores (Logcat) siga mostrando el nombre
# del archivo .java y el número de línea exacto donde ocurrió el fallo.
# ==============================
#-renamesourcefileattribute SourceFile       # Conserva el nombre del archivo fuente tras ofuscar
#-keepattributes SourceFile,LineNumberTable  # Conserva la tabla de números de línea

# ==============================
# 9. OPTIMIZACIONES AVANZADAS DE MÉTODOS
# Incrusta métodos cortos directamente donde se llaman (inlining) para ganar velocidad.
# Puede dificultar la depuración paso a paso (usar solo en Release).
# ==============================
#-optimizations method/inlining/short,method/inlining/unique
