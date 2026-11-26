# YooKassa Terminal — complete source bundle

Includes:
- desktop controller + local backend (Python/Tkinter);
- Android Studio app source;
- local `.env.example` configuration;
- GitHub Actions workflows to build an Android APK and Windows EXE;
- setup and security instructions.

## Important limits
This is a **starter integration**, not a production-certified payment terminal. Live payments charge real money. Have the merchant/account owner or an authorized adult configure the live YooKassa account. Do not send API credentials in chat.
Never commit `.env`, embed the YooKassa Secret Key in Android, or expose this development server directly to the public internet. The phone must use the official YooKassa checkout page. The backend checks payment status directly with YooKassa; the app cannot self-report payment success.
For public deployment, use HTTPS, authenticated users, server-side order/price validation, webhook verification, monitoring, and security review. This bundle uses a shared app token and local polling for a trusted LAN demo.

## Run on PC
1. Install Python 3.11+.
2. Copy `pc/.env.example` to `pc/.env`.
3. Fill in `YOOKASSA_SHOP_ID`, `YOOKASSA_SECRET_KEY`, `APP_TOKEN` and `RETURN_URL` locally.
4. In `pc`, run `python -m pip install -r requirements.txt`.
5. Run `python desktop_controller.py`.
6. The app displays the PC's LAN URL. Keep PC and phone on the same trusted Wi-Fi.
7. Enter that URL and the same `APP_TOKEN` in Android Settings.

## Build Android APK locally
Open `android` in Android Studio and choose Build → Build APK(s). The app requests internet access.

## Build Windows EXE locally
From `pc`, run `python -m pip install -r requirements.txt pyinstaller` then:
`pyinstaller --noconfirm --onefile --windowed --name YooKassaTerminal desktop_controller.py`
The EXE is in `pc/dist/`.

## Build via GitHub Actions
Push the source to a GitHub repository. The workflows under `.github/workflows/` build artifacts on pushes and manual dispatch:
- `android-apk.yml` uploads the APK as a workflow artifact.
- `windows-exe.yml` uploads the EXE as a workflow artifact.
Do not add `.env` or credentials to the repository. Workflow builds are unsigned; signing is a separate, owner-controlled step.

## Files
- `pc/desktop_controller.py` — desktop UI and local API.
- `pc/.env.example` — safe template only; no secrets.
- `android/` — Android Studio source.
- `.github/workflows/` — APK and EXE build automation.
