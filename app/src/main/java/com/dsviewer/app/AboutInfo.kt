package com.dsviewer.app

import android.text.Html
import android.text.method.LinkMovementMethod
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.IOException

/**
 * 앱 정보 창에서 여는 것: 개인정보처리방침과 저작권·공개 소프트웨어 (두 배포판이 같이 쓴다).
 * 글은 모두 앱 안에 들어 있어 인터넷 없이도 보인다.
 */
internal class AboutInfo(private val activity: AppCompatActivity) {
    private val d = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun color(attr: Int) = MaterialColors.getColor(activity.window.decorView, attr)

    /** 앱 정보 창에 넣는 글 단추 둘 */
    fun links(): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(link("개인정보처리방침") { showPrivacy() })
        addView(link("저작권 · 공개 소프트웨어") { showNotices() })
    }

    private fun link(label: String, onClick: () -> Unit) = TextView(activity).apply {
        text = label
        textSize = 15f
        setTextColor(color(androidx.appcompat.R.attr.colorPrimary))
        gravity = android.view.Gravity.CENTER_VERTICAL
        minHeight = dp(48)
        pressable()
        setOnClickListener { onClick() }
    }

    private fun View.pressable() {
        val v = TypedValue()
        if (activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, v, true)) setBackgroundResource(v.resourceId)
    }

    // ================= 개인정보처리방침 =================

    /** docs/legal/privacy.html (웹에 올리는 것과 같은 파일)의 본문 */
    private fun showPrivacy() {
        val html = read("privacy.html") ?: return
        val body = html.substringAfter("<body>").substringBefore("</body>")
        val view = TextView(activity).apply {
            text = Html.fromHtml(body, Html.FROM_HTML_MODE_COMPACT)
            textSize = 14f
            setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
            setLinkTextColor(color(androidx.appcompat.R.attr.colorPrimary))
            movementMethod = LinkMovementMethod.getInstance()
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("개인정보처리방침")
            .setView(ScrollView(activity).apply { addView(view) })
            .setPositiveButton("닫기", null)
            .show()
    }

    // ================= 저작권·공개 소프트웨어 =================

    /** [file]: 라이선스 전문 (assets) */
    private class Part(val name: String, val detail: String, val file: String)

    private val parts = listOf(
        Part("나눔 글꼴", "나눔고딕·나눔명조·나눔손글씨 붓·펜 © 2010-2011 NHN Corporation, 나눔스퀘어라운드 © 2017 NAVER Corporation\nSIL Open Font License 1.1", "fonts/Nanum-OFL.txt"),
        Part("STIX Two Text", "© 2001-2021 The STIX Fonts Project Authors\nSIL Open Font License 1.1", "fonts/STIX-OFL.txt"),
        Part("Lucide 아이콘", "© Lucide Icons and Contributors\nISC License", "licenses/lucide.txt"),
        Part("PdfBox-Android", "PDF 읽기·쓰기. © The Apache Software Foundation, Tom Roush\nApache License 2.0", "licenses/pdfbox.txt"),
        Part("Bouncy Castle", "© The Legion of the Bouncy Castle Inc.\nMIT License", "licenses/bouncycastle.txt"),
        Part("AndroidX · Material Components · Kotlin · OkHttp · Okio", "© The Android Open Source Project, Google, JetBrains, Square\nApache License 2.0", "licenses/apache-2.0.txt"),
        Part("Google ML Kit", "필기 글자 인식. ML Kit 서비스 약관(developers.google.com/ml-kit/terms)에 따라 씁니다\n안에 든 공개 소프트웨어 고지", "licenses/mlkit.txt"),
    )

    private fun showNotices() {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        box.addView(TextView(activity).apply {
            text = HANCOM_NOTICE
            textSize = 14f
            setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
            setPadding(0, 0, 0, dp(12))
        })
        for (p in parts) box.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            addView(TextView(activity).apply {
                text = p.name
                textSize = 15f
                setTextColor(color(androidx.appcompat.R.attr.colorPrimary))
            })
            addView(TextView(activity).apply {
                text = p.detail
                textSize = 13f
                setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
            })
            pressable()
            setOnClickListener { showLicense(p) }
        })
        MaterialAlertDialogBuilder(activity)
            .setTitle("저작권 · 공개 소프트웨어")
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton("닫기", null)
            .show()
    }

    /** 라이선스 전문. 수십만 자인 것도 있어 나눠 담은 목록으로 보여 준다 (보이는 만큼만 그린다) */
    private fun showLicense(p: Part) {
        val chunks = read(p.file)?.lines()?.chunked(30) { it.joinToString("\n") } ?: return
        val list = ListView(activity).apply {
            divider = null
            selector = android.graphics.drawable.ColorDrawable(0)
            adapter = object : ArrayAdapter<String>(activity, 0, chunks) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    (convertView as? TextView ?: TextView(activity).apply {
                        textSize = 12f
                        setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
                        setPadding(dp(24), 0, dp(24), 0)
                    }).apply { text = getItem(position) }
            }
        }
        MaterialAlertDialogBuilder(activity).setTitle(p.name).setView(list).setPositiveButton("닫기", null).show()
    }

    private fun read(asset: String): String? = try {
        activity.assets.open(asset).bufferedReader().use { it.readText() }
    } catch (e: IOException) {
        null
    }

    companion object {
        /** 한글 문서 형식 공개 문서의 저작권 조항이 정한 문구. 글자를 바꾸거나 빼지 않는다 (HwpReader.kt, 안내서에도 있다) */
        const val HANCOM_NOTICE = "본 제품은 한글과컴퓨터의 한글 문서 파일(.hwp) 공개 문서를 참고하여 개발하였습니다."
    }
}
