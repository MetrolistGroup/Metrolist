# Sincronización local de colecciones y valoraciones

Estado: diseño para revisión; todavía no implementado.

## Objetivo aprobado

Conectar Android y Windows mediante Wi-Fi, sin nube. Emparejar los dispositivos una vez y pulsar «Sincronizar» para combinar listas de álbumes y valoraciones. Ante dos valoraciones del mismo elemento, conservar la modificación más reciente.

Las listas de álbumes pueden contener álbumes oficiales y playlists remotas como unidades completas. La sincronización transmite esas referencias, nombres, orden y metadatos de presentación. No transmite archivos de audio, credenciales, historial ni descargas. Las playlists ordinarias de canciones quedan fuera de esta primera entrega.

## Enfoque

Se propone ampliar Device Connect, que ya proporciona descubrimiento local, conexión directa por IP, emparejamiento mutuo y transporte cifrado en Android y Windows. La sincronización de biblioteca tendrá una capacidad negociada independiente de la reproducción; emparejar o sincronizar no debe mover ni iniciar audio.

Un servicio local independiente duplicaría descubrimiento, aprobación y criptografía. Exportar e importar copias manualmente permitiría transferir datos, pero no resolvería ediciones concurrentes. Por eso se prefiere ampliar el transporte existente.

Se conservan las reglas actuales de identidad y autorización de Device Connect. Los usuarios deben resolver cualquier discrepancia de cuenta/canal o identidad antes de emparejar. La función no tendrá servidores de sincronización ni permitirá destinos públicos.

## Experiencia en ambos dispositivos

En Ajustes > Integraciones > Device Connect, activar la conexión y confirmar el mismo código en ambos equipos. Cada dispositivo conectado y compatible ofrece «Sincronizar biblioteca».

El botón muestra progreso y solo confirma éxito después de recibir la confirmación remota de persistencia. Si la otra versión no admite la función, se indica que debe actualizarse. Sin conexión, se conserva la biblioteca local y se ofrece reintentar cuando vuelva la conexión. No se programan sincronizaciones en segundo plano.

## Identidad, combinación y conflictos

Cada colección recibe un identificador global estable, distinto de su clave numérica local. Las colecciones existentes reciben uno al migrar, sin cambiar sus identificadores locales ni perder contenido. Dos listas creadas independientemente con el mismo nombre siguen siendo listas diferentes; combinarlas por nombre podría mezclar contenido ajeno.

La misma colección sincronizada conserva su identidad al renombrarse. Las altas independientes de elementos se combinan. La pertenencia se identifica por tipo e identificador canónico: una playlist con y sin prefijo VL es la misma; un álbum no se confunde con una playlist aunque compartan texto de identificador.

Las modificaciones llevan fecha y un desempate estable por identificador de operación. Para la misma valoración, nombre o pertenencia, gana la modificación más reciente. Un borrado se conserva como un registro de eliminación para que un dispositivo desconectado no resucite datos antiguos. Una edición de un elemento no restaura una colección eliminada. Crear una nueva colección produce una identidad nueva.

Para ediciones simultáneas del orden, gana la ordenación más reciente; las incorporaciones presentes únicamente en el otro dispositivo se añaden al final, conservando su orden relativo. Se requiere fecha y hora automáticas en ambos equipos para interpretar correctamente «más reciente».

Quitar una valoración también se sincroniza. Los registros de eliminación se conservan en esta primera versión, incluidos en las copias de seguridad; no se purgan por tiempo sin saber si todos los dispositivos los recibieron.

## Persistencia y protocolo

Añadir metadatos de sincronización mediante migración de Room y actualizar conversión de copias antiguas. Toda mutación local de colecciones, pertenencias, orden o valoraciones debe escribir el cambio y su versión dentro de la misma transacción.

Usar mensajes cifrados específicos y una capacidad autenticada versionada en DeviceInfoPayload. No reutilizar mensajes de reproducción ni cambiar Listen Together. Validar tipos, identificadores, puntuaciones, tamaños y referencias antes de aplicar un lote. Limitar memoria, fragmentación y duración de cada transferencia.

Cada sincronización intercambia instantáneas versionadas capturadas de forma consistente. La combinación se realiza de manera transaccional contra el estado local actual, para preservar cambios hechos mientras llega la transferencia. La confirmación remota identifica la operación aplicada. Repetir la misma transferencia no crea duplicados ni cambia el resultado.

Una desconexión puede dejar un lado actualizado y el otro pendiente; el reintento converge sin borrar datos válidos. No se promete una transacción atómica entre dos equipos. El estado visual distingue finalización de envío y confirmación remota.

## Verificación

Extender pruebas existentes de migración, copias y Device Connect: conservación de datos previos, identidades estables, repetición de intercambios, conflictos, eliminaciones, duplicados VL, desconexión antes de confirmar, capacidad ausente, mensajes no autenticados y límites de transferencia. No añadir pruebas de UI codificadas.

Compilar Android y Windows, ejecutar comprobaciones de formato y recursos, y probar manualmente con dos clientes: emparejamiento, alta desde ambos extremos, valoración con medio punto, renombrado, reordenación, eliminación y reintento tras desconexión. Documentar cualquier comprobación que no pueda ejecutarse.

## Límites de la entrega

La función exige que ambos clientes estén abiertos y accesibles en la red local. No ofrece sincronización por Internet ni modifica la biblioteca de la cuenta de YouTube. El firewall o aislamiento entre clientes del router puede impedir la conexión; se conserva la conexión directa local por IP existente.
