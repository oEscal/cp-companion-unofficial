-keepattributes Signature
-keepattributes *Annotation*
-dontwarn org.conscrypt.**
# PDFBox checks for this optional JPEG 2000 image decoder before using it.
# Ticket import extracts text and does not render embedded images.
-dontwarn com.gemalto.jp2.JP2Decoder
# PDFBox's optional public-key encryption/signature classes are outside ticket text import.
-dontwarn org.bouncycastle.**
