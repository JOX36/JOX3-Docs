# JOX3 Docs

App Android para abrir documentos y escanear, sin publicidad.

## Funciones

- Visor de PDF: zoom con dos dedos y doble toque, modo noche, ir a página, contador de páginas.
- Escáner de documentos (bordes, recorte, filtros, varias páginas) que guarda en PDF.
- Escanear HD: cámara a máxima resolución, detección de bordes en vivo, captura automática, recorte con lupa y corrección de perspectiva.
- Mis archivos: renombrar, eliminar, compartir (también varios a la vez).
- Visor de imágenes y de texto (TXT, CSV, JSON, logs…).
- Visor de Word (.docx) y Excel (.xlsx, .xls, .ods, .csv) con pestañas de hojas, búsqueda dentro del documento, modo noche y guardar como PDF.
- Herramientas PDF: unir, dividir, organizar páginas (girar, ordenar, quitar), comprimir, poner y quitar contraseña, fotos a PDF.
- Abrir PDF con contraseña y guardar copia en el celular.
- Leer texto (OCR): PDF escaneados buscables, copiar texto de PDF e imágenes, nombre sugerido, búsqueda por contenido.
- Editar PDF: texto, resaltar, dibujar, corrector, cambiar texto, firmas guardadas, imágenes/sellos y llenar formularios.
- PDF a Word (.docx) editable, con OCR para escaneos.
- Recientes y búsqueda por nombre.
- "Abrir con" y "Compartir con" desde WhatsApp, Gmail, Descargas, etc.
- Actualización automática desde los releases (se instala encima, sin desinstalar).

## Firma y versiones

- Cada merge a `main` publica un release `v1.0.N` con el APK.
- El APK siempre se firma con la misma llave (secretos `KEYSTORE_BASE64` y `KEYSTORE_PASSWORD`).
  Si la llave cambia, Android obliga a desinstalar: **no se cambia nunca**.
