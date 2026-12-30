# Lateral

*[Read it in English](README.md)*

Un launcher para Android con el dock en vertical, en un lateral, al alcance del pulgar. Desliza desde una carpeta hacia el
centro y se abre ahí mismo. El inicio es un solo scroll vertical, con iconos y widgets mezclados.

<p>
<img src="docs/img/es-home.png" width="200" alt="Pantalla de inicio, con el dock a la derecha">
<img src="docs/img/es-folder.png" width="200" alt="Una carpeta abierta">
<img src="docs/img/es-day.png" width="200" alt="Los eventos de un día">
<img src="docs/img/es-dark.png" width="200" alt="Modo oscuro">
</p>

**Beta.** De momento solo se ha probado en un móvil, un Moto G72 con Android 13. Si en el tuyo algo sale mal,
[cuéntalo aquí](https://github.com/draulpozas/lateral/issues).

## Qué hace

- **Dock** a la derecha o a la izquierda, con apps y carpetas de los colores que elijas. Mantén pulsado para ordenarlo.
- **Lista de apps** siempre abajo del dock, en lista o en cuadrícula, con buscador y apps ocultas.
- **Agenda y calendario.** Por mes o por semana. Toca un día para ver sus eventos, abrir uno o añadir otro en tu app de
  calendario. Tú eliges qué calendarios aparecen.
- **Tiempo**, según tu ubicación o en la ciudad que elijas. De noche, la luna sale en su fase real.
- **Audio**: lo que suena en cualquier app, con sus botones.
- **Widgets de otras apps**, con márgenes o a lo ancho, y **accesos directos**, como los de las webs de tu navegador.
- **Buscador**: tira del inicio hacia abajo para buscar en internet con tu navegador y tu buscador, o para leer un código
  QR. Entiende enlaces, redes wifi y contactos.
- **Aspecto**: iconos homogéneos u originales, modo oscuro, color de fondo y puntos de aviso.
- **Copia del diseño** en un archivo.

Está en español y en inglés, según el idioma del móvil.

## Instalarla

Hace falta Android 8.0 o posterior.

1. Descarga en el móvil el APK de la [última versión](https://github.com/draulpozas/lateral/releases/latest) y ábrelo.
   Android te pedirá permiso para instalar apps desde el navegador.
2. Abre Lateral y acepta usarla como pantalla de inicio. Puedes volver a la de antes cuando quieras, en los ajustes de
   Android, en aplicaciones predeterminadas.

El lector de QR es de los servicios de Google Play, así que no funciona en móviles que no los tengan. Todo lo demás, sí.

## Permisos y privacidad

Lateral no tiene cuentas, anuncios ni estadísticas de uso. Cada permiso es opcional, y se pide al usar lo que lo necesita.

| Permiso | Para qué |
|---|---|
| Calendario (solo leer) | La agenda y el calendario. Los eventos no salen del móvil, y los nuevos los crea tu app de calendario |
| Ubicación aproximada | El tiempo donde estés |
| Acceso a las notificaciones | Los puntos de aviso, que solo miran de qué app es cada una, y el widget de audio |
| Internet | El tiempo |

Lo que sale del móvil:

- Las coordenadas de tu ciudad, redondeadas a 1 km más o menos, y los nombres que escribas al buscar una ciudad van a
  [Open-Meteo](https://open-meteo.com).
- Si el tiempo sigue tu ubicación, Android busca el nombre del sitio, normalmente a través de Google.
- Lo que escribas en el buscador de internet va a tu navegador.
- El lector de QR es de Google, con [sus propias condiciones](https://developers.google.com/ml-kit/terms).

El diseño entra en la copia de seguridad de Android del propio móvil, si la tienes activada.

## Compilarla

Hacen falta el JDK 17 y el SDK de Android.

```
./gradlew testDebugUnitTest assembleRelease
```

Los tests se pasan en el ordenador, sin emulador ni móvil, y dejan capturas de todas las pantallas en
`app/build/capturas`. En [docs/development.md](docs/development.md) (en inglés) está cómo se organiza el código, cómo
traducirla y cómo firmar una versión.

## Licencia

Copyright © 2026 draulpozas.

Lateral es software libre: puedes redistribuirlo y modificarlo según la Licencia Pública General de GNU, versión 3 o, si lo
prefieres, cualquier versión posterior (GPL-3.0-or-later). Se distribuye con la esperanza de que sea útil, pero sin ninguna
garantía. El texto completo está en [LICENSE](LICENSE).

Lleva un permiso adicional para combinarla con el lector de QR de Google, que no es software libre. Ese texto y las
licencias de la letra, las librerías y los datos del tiempo están en [docs/licensing.md](docs/licensing.md).
