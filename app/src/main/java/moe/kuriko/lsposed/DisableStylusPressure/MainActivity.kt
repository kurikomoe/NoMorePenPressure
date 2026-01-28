package moe.kuriko.lsposed.DisableStylusPressure

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import android.graphics.Color
import android.view.Gravity

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val textView = TextView(this).apply {
            text = "禁用压感模块已激活\n请在 LSPosed 管理器中勾选目标应用"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
        }
        setContentView(textView)
    }
}