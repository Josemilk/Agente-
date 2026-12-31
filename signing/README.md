# Firmas fijas del proyecto

- `debug.keystore` — keystore de debug versionado (SHA fija en CI y local).
  - alias: `androiddebugkey`
  - store/key pass: `android`
- Release: el `.jks` NO se sube al repo. Vive en GitHub Secrets como Base64.

Secretos requeridos en GitHub → Settings → Secrets and variables → Actions:
- `KEYSTORE_BASE64` — salida de: `base64 -w0 my-upload-key.jks`
- `STORE_PASSWORD`
- `KEY_PASSWORD`
- `KEY_ALIAS`

Si aún tienes `KEYSTORE_PATH` apuntando a una ruta local, añade `KEYSTORE_BASE64` con el archivo codificado.
