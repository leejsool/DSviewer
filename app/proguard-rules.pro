# 배포용 빌드의 코드 최적화(R8) 예외 규칙. 이름을 바꾸거나 지우면 안 되는 것만 적는다
# (화면 XML의 뷰·액티비티, enum, ML Kit, pdfbox의 SecurityHandler 규칙은 안드로이드 기본값과 라이브러리에 이미 들어 있다)

# 오류 보고의 줄 번호를 남긴다 (Play Console은 AAB에 든 mapping 파일로 원래 이름을 되살린다)
-keepattributes SourceFile,LineNumberTable

# 오류 안내에 예외 이름을 보여 주고, 암호 걸린 PDF는 예외 이름(…Password…)으로 알아본다
-keepnames class * extends java.lang.Throwable

# Bouncy Castle(암호 걸린 PDF)은 알고리즘 클래스를 문자열 이름으로 찾아 만든다
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }

# pdfbox의 JPEG2000 해독기는 넣지 않은 선택 라이브러리다 (없으면 pdfbox가 알아서 오류로 처리한다)
-dontwarn com.gemalto.jp2.**

# ML Kit(필기 인식) 안의 Random 하위 클래스는 "생성이 끝났는지"를 final 필드로 확인한다. R8은 그 값이 늘 true라고 보고
# 검사를 없애, 부모 생성자가 setSeed를 부를 때 예외가 나서 필기 검색이 안 된다 (2026-12-29 확인). 필드를 남겨 막는다
-keepclassmembers class * extends java.util.Random { <fields>; }
