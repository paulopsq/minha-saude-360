# Regras do ProGuard/R8 — Minha Saúde 360°
# O app é um wrapper WebView: as classes do bridge JavaScript precisam
# ser mantidas, senão o R8 pode renomear/remover os métodos expostos.
-keepclassmembers class br.com.minhasaude360.MainActivity$AndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class br.com.minhasaude360.MainActivity { *; }

# WebView
-keepclassmembers class * extends android.webkit.WebViewClient {
    public *;
}
-keepclassmembers class * extends android.webkit.WebChromeClient {
    public *;
}

# LevelDB puro em Java (v1.0.5 — recuperação nativa dos dados antigos):
# o carregamento do descompressor Snappy é feito por reflexão
# (org.iq80.leveldb.util.Snappy carrega Snappy$IQ80Snappy por nome),
# por isso as classes precisam ser mantidas com os nomes originais.
-keep class org.iq80.leveldb.** { *; }
-keep class org.iq80.snappy.** { *; }
# Referências opcionais que nunca são executadas neste app, mas que o
# R8 cobra no build: o codec Hadoop do snappy (hadoop-core é "provided"
# no POM) e o SPI xerial do leveldb (snappy-java é opcional; o SPI
# iq80, puro em Java, é tentado primeiro e o carregamento por reflexão
# engole a ausência do xerial em runtime).
-dontwarn org.apache.hadoop.**
-dontwarn org.xerial.snappy.**
