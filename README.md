# JOX3 Docs

App Android para abrir documentos y escanear, sin publicidad.

## Funciones (etapa 1)

- Visor de PDF: zoom con dos dedos y doble toque, modo noche, ir a página, contador de páginas.
- Escáner de documentos (bordes, recorte, filtros, varias páginas) que guarda en PDF.
- Mis escaneos: renombrar, eliminar, compartir.
- Visor de imágenes y de texto (TXT, CSV, JSON, logs…).
- Recientes y búsqueda por nombre.
- "Abrir con" y "Compartir con" desde WhatsApp, Gmail, Descargas, etc.
- Actualización automática desde los releases (se instala encima, sin desinstalar).

## Próximas etapas

2. Visor de Word y Excel.
3. Herramientas PDF: unir, dividir, rotar, comprimir, contraseña, imágenes a PDF.
4. Edición de PDF: texto, resaltado, dibujo, firmas, formularios.
5. Conversión Word ↔ PDF y OCR.

## Firma y versiones

- Cada merge a `main` publica un release `v1.0.N` con el APK.
- El APK siempre se firma con la misma llave (secretos `KEYSTORE_BASE64` y `KEYSTORE_PASSWORD`).
  Si la llave cambia, Android obliga a desinstalar: **no se cambia nunca**.
