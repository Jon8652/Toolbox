# PDFBox references this compile-only JPEG 2000 codec in its JPX rendering filter.
# The merge engine copies image streams without decoding or encoding JPEG 2000.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder

# AndroidX Core references the public legacy fingerprint API only on Android 8–9.
# Android 17 SDK stubs omit this package. The newer path uses BiometricPrompt.
-dontwarn android.hardware.fingerprint.FingerprintManager
-dontwarn android.hardware.fingerprint.FingerprintManager$*
