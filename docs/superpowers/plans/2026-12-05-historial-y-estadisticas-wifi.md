# Historial y estadísticas compartidos por Wi‑Fi

Propuesta para revisar antes de implementar. Amplía el [plan de sincronización de biblioteca](2026-12-05-local-library-sync.md) para que Android y Windows puedan mostrar la suma de las escuchas registradas por Metrolist.

## Qué recomiendo

**Sincronizar las escuchas individuales y calcular las estadísticas en cada dispositivo.** Así una misma escucha conserva su identidad al volver a transferirse. Dos escuchas reales de la misma canción siguen contando por separado. Por ejemplo, 2 reproducciones y 6 minutos en Android más 3 reproducciones y 9 minutos en Windows deben dar 5 reproducciones y 15 minutos en ambos después de sincronizar.

**Añadir «Escuchas de Metrolist» como fuente en Estadísticas, con los filtros Total, Celular y PC.** Total es la vista inicial. Los tres filtros actualizan los conteos, el tiempo medido, los rankings y los gráficos para el mismo periodo. El registro conserva el tipo de dispositivo de origen al sincronizar, incluso al abrir las estadísticas en el otro equipo. Si una escucha antigua no tiene origen verificable, aparece en Total y se indica que hay escuchas sin dispositivo identificado. La vista actual conserva el historial combinado con YouTube y Last.fm cuando están habilitados. YouTube a veces solo entrega la fecha, y la combinación que hace hoy la app por canción y día es aproximada.

**Reutilizar el botón de sincronización y mostrar qué se comparte.** En Ajustes → Integraciones → Device Connect, un interruptor «Incluir historial de escucha» identifica los datos que viajarán. Propongo que ambos equipos lo habiliten antes del primer intercambio y que recuerden la elección. En la misma acción se pueden sincronizar listas de álbumes, valoraciones e historial. Una fecha de última sincronización confirmada ayuda a distinguir estadísticas actualizadas de datos pendientes.

**Compartir también los borrados de las escuchas sincronizadas.** La siguiente sincronización aplica el borrado al otro equipo. El registro de eliminación evita que un equipo desconectado o una copia antigua vuelva a introducir esa escucha. Una confirmación al borrar historial en bloque debe explicar ese efecto. Esta acción opera sobre el historial local compartido. Las acciones sobre el historial de YouTube conservan su flujo actual.

## Qué aplazar

- Sincronización automática, en segundo plano o fuera de casa. La primera entrega debe funcionar con ambos equipos abiertos y conectados a la misma red.
- Gráficos comparativos nuevos, desglose por equipo individual y estadísticas precalculadas. Los filtros Total, Celular y PC reutilizan la pantalla actual.
- Sincronizar credenciales, audio, descargas, historial importado de YouTube o Last.fm y ajustes de filtros. Comparar cifras con el mismo intervalo, zona horaria y filtros. La sincronización de preferencias puede evaluarse si la comparación resulta confusa.

## Orden de trabajo

1. **Verificar la base antes de ampliarla.** Confirmar en Android y Windows que Device Connect empareja, intercambia listas de álbumes y valoraciones, y confirma la persistencia en el otro dispositivo. Revisar la prueba de emparejamiento que agotó su tiempo de espera y distinguir un fallo reproducible de una demora aislada. Mantener instaladores verificados para recuperación.
2. **Dar una identidad persistente a cada escucha.** Revisar `HistoryStore.kt`, la tabla `event`, el historial importado y las copias de seguridad. Registrar el origen al crear una escucha y conservarlo al sincronizar y restaurar. La migración asignará una identidad global a cada evento local y conservará catálogo, fecha y tiempo medido. Una copia posterior a la migración conserva esa identidad y su origen. Investigar si respaldos antiguos aportan procedencia fiable antes de combinar registros existentes. Si dos registros antiguos no se pueden identificar como la misma escucha, conservar ambos y documentar la limitación en vez de deduplicar por título o por día.
3. **Intercambiar historial mediante Device Connect.** Ampliar el protocolo con una capacidad negociada para historial. Intercambiar lotes pequeños, cifrados y reanudables, empezando por el historial existente y enviando cambios posteriores en sucesivas sincronizaciones. Confirmar cada lote después de guardarlo. Los registros recibidos conservan su identidad y no generan un nuevo envío de escucha a YouTube o Last.fm. Una interrupción permite reintentar sin duplicar eventos. Revisar el comportamiento cuando los dos equipos pulsan el botón a la vez.
4. **Recalcular y refrescar las estadísticas.** Usar la consulta compartida de `HistoryStats.kt` para incluir los eventos de ambos equipos en «Escuchas de Metrolist» y aplicar el filtro de origen antes de calcular las cifras. Revisar totales, rankings y gráficos, y refrescar Historial y Estadísticas al concluir el intercambio. Conservar la hora real de la reproducción y el tiempo efectivamente medido. Comprobar filtros de fecha, días y horas en ambas plataformas.
5. **Probar con datos de ambos lados y preparar los paquetes.** Verificar migración y restauración, intercambio inicial, reapertura, reconexión, borrados, compatibilidad con la versión anterior y confirmación de persistencia. Compilar y probar el APK y el ZIP con dos clientes emparejados. Documentar cualquier comprobación que requiera un teléfono físico.

## Criterios para aceptar la entrega

| Caso | Resultado esperado |
| --- | --- |
| Android registra 2 escuchas y 6 minutos. Windows registra 3 escuchas y 9 minutos. | En ambas apps, Celular muestra 2 escuchas y 6 minutos, PC muestra 3 y 9, y Total muestra 5 y 15 para el mismo periodo. |
| Se restaura una escucha antigua cuyo dispositivo de origen no se puede comprobar. | La escucha aparece en Total, se indica que su origen no está identificado y nunca se atribuye al equipo que restauró el respaldo. |
| Los dos escuchan la misma canción en ocasiones distintas. | Se conservan ambas reproducciones. |
| Se repite la sincronización, se reinicia o se reintenta tras perder Wi‑Fi. | El resultado final conserva los mismos conteos y tiempos. |
| Una escucha local también aparece importada de YouTube. | La vista «Escuchas de Metrolist» la cuenta una vez. La vista combinada conserva las reglas actuales y comunica el carácter aproximado de la deduplicación remota cuando corresponda. |
| Se borra una escucha en Android mientras Windows está desconectado. | Tras sincronizar, la escucha se elimina del historial compartido de ambos y una copia anterior no la recupera si conserva la identidad. |
| Algún equipo tiene una versión anterior o mantiene el historial deshabilitado. | Se explica el estado del historial y las funciones compatibles de biblioteca siguen disponibles. |

La implementación empieza cuando se revise esta propuesta. Esta revisión no cambia el código de la app ni sus instaladores.
