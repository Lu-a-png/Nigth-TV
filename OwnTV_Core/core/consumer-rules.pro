# Keep rules that :core imposes on anything consuming it. Empty for now: the rules that protect
# core's code live in each app's proguard-rules.pro. The
# file is declared by consumerProguardFiles so that moving a rule here later is a one-line change
# rather than a build-config change.

# Enif (NewPipeExtractor): Rhino executa o desafio JS por reflexao.
-keep class org.mozilla.javascript.** { *; }
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
# Rhino referencia classes de JDK desktop que nao existem no Android
# (beans/script/dynalink sao caminhos opcionais, nunca executados aqui):
# sem dontwarn o R8 aborta o release com "Missing class".
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
