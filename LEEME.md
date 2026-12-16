# PRIVATE MINER MOBILE

Android 10 o superior, procesador de 64 bits (arm64). Mina Monero en la CPU del teléfono.

## Instalar desde el celular
1. Abre este repositorio en el navegador del celular y entra en **Releases** (columna derecha o pestaña Code).
2. Abre la versión más reciente y toca **PrivateMiner-debug.apk** para descargarlo.
3. Abre el archivo descargado. Android pedirá permitir instalar apps de este origen (navegador o Archivos): actívalo y vuelve atrás.
4. Pulsa **Instalar**. Si Play Protect avisa, elige "Instalar de todos modos".
5. Para actualizar, instala el APK nuevo encima: la clave de firma es fija y no pierdes el historial.

La compilación es automática: cada cambio en `main` genera un APK nuevo en Releases (tarda unos 15 a 25 minutos). Si falla, mira la pestaña **Actions**.

## Avisos
- Google Play prohíbe la minería en el teléfono: esta app solo se instala manualmente.
- Play Protect o un antivirus pueden marcarla por incluir XMRig.
- La conexión al pool va sin cifrar (puerto 3333).
- La clave de firma es de pruebas y está en el repositorio: usa el repositorio en privado.
- Si el sistema detiene la app, pon su batería en "Sin restricciones".
- XMRig (GPL-3.0) dona un 1 % a sus desarrolladores.

## Panel
El diseño está en `app/src/main/assets/index.html`, incluido en el APK. No necesita Base44 ni internet para mostrarse.
