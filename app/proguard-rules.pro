# El lector de QR crea estas clases por su nombre. Las reglas que trae guardan la clase, pero no su constructor.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
-keep class * implements com.google.android.datatransport.runtime.backends.BackendFactory { <init>(); }
