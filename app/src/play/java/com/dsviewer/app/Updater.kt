package com.dsviewer.app

import android.content.Context
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 구글 플레이 판의 앱 정보 창. 새 버전은 플레이 스토어가 알아서 설치하므로 앱은 확인도 내려받기도 하지 않는다.
 * (스토어 밖에서 스스로 업데이트하는 앱은 플레이 정책 위반이라, GitHub 판의 코드는 이 판에 아예 들어가지 않는다)
 * 쓰는 쪽(MainActivity·ViewerActivity)이 배포판을 가리지 않도록 src/github 의 Updater 와 이름·함수를 맞춘다.
 */
class Updater(private val activity: AppCompatActivity) {

    fun show() {
        val d = activity.resources.displayMetrics.density
        val pkg = activity.packageManager.getPackageInfo(activity.packageName, 0)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (24 * d).toInt()
            setPadding(p, (8 * d).toInt(), p, 0)
        }
        box.addView(TextView(activity).apply {
            text = "버전  ${pkg.versionName}  (${pkg.longVersionCode})"
            textSize = 17f
            setTextColor(MaterialColors.getColor(activity.window.decorView, com.google.android.material.R.attr.colorOnSurface))
            setPadding(0, 0, 0, (8 * d).toInt())
        })
        box.addView(AboutInfo(activity).links())
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("앱 정보")
            .setView(box)
            .setPositiveButton("닫기", null)
            .setNeutralButton("건의 · 오류 신고", null)
            .show()
        // 건의 창을 닫으면 앱 정보 창으로 돌아오게 직접 건다
        dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener { Feedback(activity).show() }
    }

    fun autoCheck() = Unit

    fun onResume() = Unit

    companion object {
        fun clearOld(@Suppress("UNUSED_PARAMETER") ctx: Context) = Unit
    }
}
