package moe.kuriko.lsposed.DisableStylusPressure

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.view.MotionEvent.AXIS_ORIENTATION
import android.view.MotionEvent.AXIS_PRESSURE
import android.view.MotionEvent.AXIS_TILT
import android.view.View
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.YukiHookAPI
import com.highcapable.yukihookapi.annotation.xposed.InjectYukiHookWithXposed
import com.highcapable.yukihookapi.hook.xposed.proxy.IYukiHookXposedInit
import kotlin.math.abs
import androidx.core.content.edit
import com.highcapable.yukihookapi.hook.log.YLog
import java.util.Locale

@InjectYukiHookWithXposed
object HookEntry : IYukiHookXposedInit {
    private const val TAG = "DSP"
    private const val CHANNEL_ID = "DSP_NOTIFY"
    private const val NOTIFY_ID = 114514

    // 广播 Action 变量
    private const val ACTION_ADD = "moe.kuriko.DSP_ADD"
    private const val ACTION_SUB = "moe.kuriko.DSP_SUB"
    // 定义配置存储名
    private const val PREFS_NAME = "dsp_module_config"

    private val receiverMap = mutableMapOf<Int, BroadcastReceiver>()

    private var lastClickTime = 0L

    object CachedPressure {
        var value: Float = 0.3f
    }

    init {
        YLog.Configs.tag = TAG
    }

    override fun onHook() = YukiHookAPI.encase {
        fun getPerAppPressure(context: Context): Float {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return sp.getFloat("pressure_value", 0.3f)
        }
        fun setPerAppPressure(context: Context, p: Float) {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            CachedPressure.value = p
            sp.edit { putFloat("pressure_value", p)}
        }

        val buttonTag = "DSP_FAB"
        fun buildButtonText(p: Float): String {
            return "压感: ${String.format(Locale.CHINA, "%.1f", p)}"
        }

        loadApp {
            "android.app.Activity".toClass().resolve().let { activityClass ->
                activityClass.method { name = "onCreate"; parameterCount = 1 }.first().hook {
                    after {
                        val context = instance<Activity>()
                        val contextHash = context.hashCode()
                        if (receiverMap.containsKey(contextHash)) return@after

                        val filter = IntentFilter().apply {
                            addAction(ACTION_ADD)
                            addAction(ACTION_SUB)
                        }
                        // 注册接收器
                        val receiver = object : BroadcastReceiver() {
                            override fun onReceive(ctx: Context, intent: Intent) {
                                var currentPressure = getPerAppPressure(ctx)
                                val currentTime = System.currentTimeMillis()
                                // 如果两次接收时间小于 100ms，判定为重复触发，直接跳过
                                // 这可能是一个 bug，会连续收到两次 broadcast
                                if (currentTime - lastClickTime < 100) return
                                lastClickTime = currentTime

                                when (intent.action) {
                                    ACTION_ADD -> currentPressure =
                                        (currentPressure + 0.1f).coerceAtMost(1.0f)

                                    ACTION_SUB -> currentPressure =
                                        (currentPressure - 0.1f).coerceAtLeast(0.0f)
                                }
                                // 保存到配置并更新通知栏
                                setPerAppPressure(ctx, currentPressure)
                                updateNotification(ctx, currentPressure)

                                if (ctx is Activity) {
                                    val fab = ctx.window.decorView.findViewWithTag<android.widget.Button>(buttonTag)
                                    fab?.text = buildButtonText(currentPressure)
                                }
                            }
                        }
                        @SuppressLint("UnspecifiedRegisterReceiverFlag")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                        } else {
                            context.registerReceiver(receiver, filter)
                        }

                        receiverMap[contextHash] = receiver
                    }
                }

                // 3. 前台显示通知，后台移除通知
                activityClass.method { name = "onResume" }.first().hook {
                    after {
                        val activity = instance<Activity>()
                        val p = getPerAppPressure(activity)
                        updateNotification(instance(), p)

                        val decorView = activity.window.decorView as android.view.ViewGroup

                        if (decorView.findViewWithTag<View>(buttonTag) != null) return@after

                        val fab = android.widget.Button(activity).apply {
                            val p = getPerAppPressure(activity)
                            tag = buttonTag
                            text = buildButtonText(p)
                            alpha = 0.3f // 半透明，不遮挡笔记
                            setBackgroundColor(android.graphics.Color.LTGRAY)

                            var lastX = 0f
                            var lastY = 0f
                            var isMoving = false

                            setOnTouchListener { v, event ->
                                when (event.action) {
                                    android.view.MotionEvent.ACTION_DOWN -> {
                                        lastX = event.rawX
                                        lastY = event.rawY
                                        isMoving = false
                                    }
                                    android.view.MotionEvent.ACTION_MOVE -> {
                                        val dx = event.rawX - lastX
                                        val dy = event.rawY - lastY

                                        // 简单的防抖：移动距离超过 10 像素才认为是在拖动
                                        if (abs(dx) > 10 || abs(dy) > 10) {
                                            v.x += dx
                                            v.y += dy
                                            lastX = event.rawX
                                            lastY = event.rawY
                                            isMoving = true
                                        }
                                    }
                                    android.view.MotionEvent.ACTION_UP -> {
                                        // 如果没有移动，则视为点击，切换压感
                                        if (!isMoving) {
                                            v.performClick()
                                        }
                                    }
                                }
                                true // 拦截事件
                            }

                            setOnClickListener {
                                // 点击循环切换：0.1 -> 0.3 -> 0.5 -> 0.8 -> 1.0
                                var p = getPerAppPressure(activity)
                                p = if (p >= 0.95f) 0.1f else p + 0.1f
                                setPerAppPressure(activity, p)
                                text = buildButtonText(p)
                                updateNotification(activity, p)
                            }
                        }

                        // 把按钮放在屏幕右下角
                        val params = android.widget.FrameLayout.LayoutParams(
                            250, 100, android.view.Gravity.BOTTOM or android.view.Gravity.END
                        ).apply { setMargins(0, 0, 50, 100) }

                        decorView.addView(fab, params)
                    }
                }

                activityClass.method { name = "onPause" }.first().hook {
                    after {
                        val manager =
                            instance<Activity>().getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        manager.cancel(NOTIFY_ID)
                    }
                }

                activityClass.method { name = "onDestroy" }.first().hook {
                    before {
                        val context = instance<Activity>()
                        val contextHash = context.hashCode()
                        receiverMap.remove(contextHash)?.let { receiver ->
                            context.unregisterReceiver(receiver)
                        }
                    }
                }
            }

            "android.view.MotionEvent".toClass().resolve().let { eventClass ->
                val pressureMethods = listOf("getPressure", "getHistoricalPressure")
                pressureMethods.forEach { mName ->
                    eventClass.method { name = mName }.forEach {
                        it.hook { after { result = CachedPressure.value  } }
                    }
                }

                eventClass.method { name = "getAxisValue" }.forEach {
                    it.hook {
                        after {
                            val axis = args[0] as? Int
                            when (axis) {
                                AXIS_PRESSURE -> result = CachedPressure.value
                                AXIS_TILT, AXIS_ORIENTATION -> result = 0.0f
                            }
                        }
                    }
                }
            }
        }
    }

    // 更新通知栏的私有函数
    private fun updateNotification(context: Context, value: Float) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel =
            NotificationChannel(CHANNEL_ID, "压感控制", NotificationManager.IMPORTANCE_LOW)
        manager.createNotificationChannel(channel)

        // 创建 PendingIntent
        val intentAdd = Intent(ACTION_ADD).setPackage(context.packageName)
        val intentSub = Intent(ACTION_SUB).setPackage(context.packageName)
        val pAdd = PendingIntent.getBroadcast(
            context,
            1,
            intentAdd,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pSub = PendingIntent.getBroadcast(
            context,
            2,
            intentSub,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle("触控笔当前压感: ${String.format(Locale.CHINA, "%.1f", value)}")
            .setContentText("小米：长按通知可显示按钮\n点击按钮修改压感强度。")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "+0.1", pAdd).build())
            .addAction(Notification.Action.Builder(null, "-0.1", pSub).build())
            .build()

        manager.notify(NOTIFY_ID, notification)
    }
}