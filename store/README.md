# Ficha y formularios de Google Play

Material para publicar Luma en Google Play. Los textos van en `es-ES` y `en-US`; las capturas usan la variante de demostración, con datos ficticios. Cambiar algo aquí no cambia la tienda: se copia a mano en Play Console.

Esta carpeta es pública. No pongas aquí direcciones, teléfonos, documentos ni contraseñas.

## Ficha de la tienda

| Campo | Archivo o valor | Límite |
|---|---|---|
| Nombre de la app | `title.txt` | 30 caracteres |
| Descripción breve | `short_description.txt` | 80 |
| Descripción completa | `full_description.txt` | 4.000 |
| Icono | `icon.png` | 512 × 512 |
| Gráfico destacado | `feature_graphic.png` | 1024 × 500 |
| Capturas de teléfono | `screenshots/`, en orden | de 2 a 8 |
| Categoría | Finanzas (gratuita) | |
| Correo | el correo público del desarrollador | |
| Teléfono y sitio web | vacíos | |

El sitio web se deja vacío a propósito: el repositorio puede llevar un botón de donar, y Google rechaza enlaces a donaciones para particulares. Por lo mismo, ni la app ni la política de privacidad enlazan al repositorio.

## Contenido de la app

| Formulario | Respuesta | Por qué |
|---|---|---|
| Política de privacidad | la dirección web de `docs/privacy` | Es el mismo texto que se lee en Ajustes |
| Anuncios | No | |
| Acceso a la app | Toda la funcionalidad está disponible sin acceso especial | No hay cuentas. Conviene añadir la nota de abajo: hace falta un bloqueo de pantalla |
| Clasificación de contenido | Categoría de utilidades y «No» a todo | No hay violencia, apuestas, compras ni contacto entre usuarios |
| Público objetivo | 18 años o más | Coincide con la política de privacidad |
| Seguridad de los datos | No recoge ni comparte datos | Todo se procesa en el móvil. Google solo cuenta como recogida lo que sale de él; la descarga del modelo no lleva datos del usuario y la IP no se usa para nada. Las copias y los CSV los saca el usuario |
| ID de publicidad | No | El manifiesto no pide ese permiso |
| Funciones financieras | La app no ofrece ninguna función financiera | Ninguna opción del formulario describe un cuaderno de gastos. Ver la duda de abajo |
| App gubernamental, noticias, salud | No | |
| Servicio en primer plano | `dataSync`, «Network transfer: Upload or download» | Ver abajo |

Nota para el acceso a la app:

> No account is needed. Luma requires a device screen lock (PIN, pattern, password or fingerprint) because it protects the local encrypted database. If the test device has none, please set one before opening the app. The assistant is optional and downloads a model of 1.4 to 2.6 GB only when the user asks for it.

### Funciones financieras

La [política de Google](https://support.google.com/googleplay/android-developer/answer/9876821) habla de productos y servicios «relacionados con la gestión o inversión de dinero», con ejemplos como bancos, préstamos, inversión y criptomonedas, y esos exigen una cuenta de empresa. No dice si un cuaderno de gastos cuenta. Luma no guarda ni mueve dinero, no se conecta a bancos, no presta, no invierte y no da consejos personalizados, así que la respuesta es que no ofrece ninguna función financiera. Si Google lo ve de otra forma en la revisión, esta es la descripción exacta para contestar:

> Luma is an offline notebook for income and expenses that the user types in manually. It does not hold, move, lend or invest money, does not connect to banks or payment services, and does not offer financial products or personalized advice.

### Servicio en primer plano

Google pide una descripción, qué pasa si se retrasa o se interrumpe, y un vídeo en el que el usuario inicie la descarga.

> The user can choose to download an on-device AI model (1.4 to 2.6 GB) for the optional assistant. The download starts only when the user taps the download button, shows a progress notification and can be cancelled at any time. The foreground service keeps this large, user-initiated download running if the user leaves the app.

> If the task is deferred, the user waits in front of a download they just requested and that does not start. If it is interrupted, the download stops and the assistant stays unavailable until it is resumed; the rest of the app keeps working.

## Que la dirección del titular no sea pública

Google enseña la dirección completa de una cuenta personal si gana dinero en Google Play o si se declara comerciante ([datos públicos](https://support.google.com/googleplay/android-developer/answer/13628312), [comerciantes](https://support.google.com/googleplay/android-developer/answer/17594752)). Antes de enviar cada versión:

- la app es gratuita, sin compras, suscripciones ni anuncios, y la cuenta no tiene perfil de comercio;
- la declaración de comerciante sigue siendo cierta. Si las donaciones por GitHub dejan de ser ocasionales, hay que revisarla antes;
- ni la ficha, ni la política, ni los correos de respuesta incluyen la dirección;
- tras publicar en la prueba interna, se abre la ficha desde otra cuenta y se comprueba qué datos del desarrollador aparecen.

Los [requisitos por país](https://support.google.com/googleplay/android-developer/answer/6223646) se revisaron el 2 de enero de 2027: los que piden una dirección o un teléfono públicos afectan a apps de pago o con compras (Japón) o a desarrolladores con sede en Corea. Hay que volver a mirarlos si cambia algo de lo anterior.

## Textos de la IA

Google exige un botón para denunciar contenido a las apps que [generan contenido con IA](https://support.google.com/googleplay/android-developer/answer/13985936). Luma no enseña textos escritos por el modelo: las frases son fijas y las cifras las calcula la app. Si eso cambia, hay que añadir ese botón antes de publicar.
