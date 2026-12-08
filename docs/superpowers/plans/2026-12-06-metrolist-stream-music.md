# Plan de trabajo para la música del stream con Metrolist

**Objetivo.** Mostrar en Winamp la canción que suena en Metrolist para Windows y permitir que el chat envíe enlaces para agregar canciones al final de su fila.

**Alcance propuesto.** Meld Studio, Metrolist y los servicios de `C:\Users\mvergara\Documents\Nacho\podcast` funcionan en el mismo PC. La ejecución se inicia cuando el usuario la solicite. Winamp se puede entregar por separado. El comando de chat depende de confirmar primero cómo acceder a la fila.

## 1. Mostrar Metrolist en Winamp

- [ ] Comprobar en Windows que la instalación que se usa en el stream aparece en las sesiones multimedia de Windows y registrar su identificador de aplicación. El código de Metrolist publica título, artista, álbum, portada, duración y estado mediante `desktopApp/src/jvmMain/kotlin/com/metrolist/desktop/utils/SystemMediaManager.kt`. Confirmar qué campos entrega Windows en esa instalación.
- [ ] Adaptar `podcast/services/winamp/spotify-session.ps1` y `winamp-bridge.js` para seleccionar explícitamente la sesión de Metrolist. Reutilizar la extracción de portada y los eventos del overlay. Configurar la nueva fuente en el arranque del stream y actualizar el panel de control, si muestra el proveedor anterior. Mantener la URL que consume Meld en el puerto 7887.
- [ ] Comprobar en Meld que se actualizan título, artista y portada cuando están disponibles, que pausa y cambio de pista se reflejan, que el aviso sale una sola vez por cambio esperado, y que el panel borra información antigua al cerrar Metrolist y se recupera al reabrirlo. Repetir con Spotify abierto para verificar que no se selecciona su sesión.

## 2. Confirmar cómo agregar canciones a la fila de Metrolist

- [ ] Revisar en la versión instalada las interfaces que pueden aceptar una inserción desde otro proceso. [El issue #3709](https://github.com/MetrolistGroup/Metrolist/issues/3709) registra el trabajo relacionado con control remoto. Verificar qué se entregó en escritorio y si existe una interfaz adecuada para un bot. Device Connect tiene una operación interna ADD entre clientes emparejados. El manejo de enlaces de escritorio también existe, pero se debe distinguir abrir un enlace de agregarlo al final.
- [ ] Si hay una interfaz compatible, reutilizarla y comprobar su confirmación de resultado. Si no la hay, proponer antes de implementar un acceso local de escritorio, habilitado explícitamente, restringido a `127.0.0.1` y autenticado. Limitarlo a agregar un video por solicitud. Verificar en el issue y PR relacionados el alcance de cualquier trabajo existente antes de ampliar el código de Metrolist.
- [ ] En la ruta aprobada, resolver el ID con los mecanismos existentes de Metrolist, como `YouTubeRepository.getSongMetadata(videoId)`, y reutilizar las reglas de reproducción de `PlayerState.addToQueue`. Ese método devuelve `Unit` y puede ignorar o delegar una solicitud, así que la respuesta debe comprobar que la canción se agregó a la fila local. Para la primera versión, proponer rechazar las solicitudes con un mensaje claro si la fila está vacía o si la reproducción está en un dispositivo remoto. Esto permite garantizar que un mensaje del chat nunca arranca ni cambia la canción en curso.
- [ ] Probar primero una solicitud desde el PC sin pasar por el chat. Comprobar que agrega una sola canción al final de las pistas ya en fila, conserva la canción y posición actuales, y devuelve un resultado claro para pista no disponible, duplicado, fila vacía o integración desactivada. Si cambia código de Metrolist, aplicar el formato y los checks de escritorio de `docs/checks.md` antes de revisión.

## 3. Activar el comando de chat

- [ ] Añadir `!cancion <enlace>` al receptor y al bot existentes en `podcast/services/chat-bot/` (`receiver.html`, `bot-core.js` y `chat-bot.js`). El receptor ya recibe Twitch y Kick mediante Meld Firehose y TikTok mediante TikFinity. En la primera versión, aceptar enlaces directos de un video de YouTube o YouTube Music, incluidos enlaces cortos de YouTube. Extraer el ID del enlace sin visitar la URL enviada por el chat. Rechazar listas sin un video individual y URLs de otros sitios.
- [ ] Proponer un interruptor de solicitudes en el panel, un intervalo entre pedidos por usuario y deduplicación de los eventos recibidos. Enviar la confirmación solo después de que Metrolist confirme la inserción. Usar el canal de origen cuando el bot tenga permiso para publicar y reflejar el resultado en el panel si el envío al chat falla.
- [ ] En una prueba fuera del directo habitual, verificar recepción en las plataformas conectadas, enlace válido e inválido, repetición del mismo mensaje, Metrolist cerrado, confirmación al agregar y funcionamiento de `!comandos`. Documentar cómo activar la fuente de Winamp y cómo habilitar, pausar y diagnosticar las solicitudes.

**Orden de ejecución propuesto.** Winamp primero. Después, prueba local de la fila. Al final, conectar el chat y comprobar el recorrido completo. El punto de decisión es la interfaz de escritorio de la etapa 2: si hace falta modificar Metrolist, revisar ese cambio antes de conectar el bot.
