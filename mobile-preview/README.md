# Mobile v15 playback preview

This build applies the included Java and JavaScript changes to the exact MoonCat Mobile v15 preview APK. It requires Python with Pillow, JDK 17, Android SDK Platform 36, and Build Tools 36.0.0. The original APK is an input to the build. Set `MOONCAT_MOBILE_PREVIEW_STORE_PASSWORD` to the password for your preview signing keystore.

```sh
python3 mobile-preview/build.py \
  --base MoonCat-Mobile-v15-preview.apk \
  --sdk "$ANDROID_HOME" --jdk "$JAVA_HOME" \
  --keystore mooncat-preview.p12 --alias mooncat-test \
  --out MoonCat-Mobile-v15-preview.2.apk
```

The Android package is `dev.mooncat.mobile.v3.testing`. This release uses its own app data. The preview checks initial direct media responses before opening playback and retains the native player's fallback list. A short media sample cannot establish sustained throughput, subtitle support, or decoder compatibility. Torrent readiness depends on the included native player. Phone pairing continues to use the TV's local QR pairing workflow.
