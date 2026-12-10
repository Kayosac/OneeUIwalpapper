package com.kayo.infowall

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/**
 * «Страж касаний» — служба специальных возможностей: замечает нажатия лаунчера и открытие окон.
 *
 * Лаунчер отдаёт обоям копию ВСЕХ касаний, в том числе по иконкам в меню приложений, в папках,
 * в контекстных меню. Обои спрашивают стража в момент тапа: если в точке лежит иконка, папка,
 * всплывающее меню, поиск или чужое окно — тап принадлежит им, обои ничего не делают.
 * Если там только пустая страница рабочего стола — тап наш.
 *
 * Служба смотрит дерево окон только в момент тапа по обоям и только вокруг точки тапа;
 * ничего не сохраняет, не отправляет и не нажимает, событий не обрабатывает.
 */
class TapGuardService : AccessibilityService() {

    override fun onServiceConnected() { instance = this }
    /**
     * Нажатия лаунчера (иконка, папка, пункт меню, долгое нажатие) и смена окон (открылось приложение,
     * всплыла папка): обои отменяют свой тап, если такое пришло сразу после него. Запоминаем только время
     * и тип — без текста.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return                       // свои окна — их отсекает OwnUi
        val launcher = pkg == homePackage()
        val type = e.eventType
        val counted = when (type) {
            // нажатие в лаунчере — только по небольшому элементу (иконка, папка, пункт меню);
            // клик по самой странице стола (так шлёт One UI после обновления) — это тап по обоям, не считаем
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> launcher && smallSource(e)
            // новое окно приложения (открылось приложение, всплыла папка лаунчера); системные окна
            // (строка состояния, панель задач, боковая панель) — не считаем
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> appWindow(e.windowId)
            else -> false
        }
        val desc = "${if (launcher) "лаунчер" else pkg} · ${AccessibilityEvent.eventTypeToString(type)} · ${e.className?.toString()?.substringAfterLast('.')}"
        if (counted) {
            lastLauncherEventAt = android.os.SystemClock.uptimeMillis()
            lastEvent = desc
        } else if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || launcher) {
            lastSkipped = desc
        }
    }

    /** Источник нажатия — не страница стола целиком (меньше 40 % экрана). Неизвестен — считаем небольшим. */
    private fun smallSource(e: AccessibilityEvent): Boolean {
        val n = e.source ?: return true
        val r = Rect(); n.getBoundsInScreen(r)
        val dm = resources.displayMetrics
        return r.width().toDouble() * r.height() < 0.4 * dm.widthPixels * dm.heightPixels
    }

    /** Окно события — обычное окно приложения (не системное). Не нашли — считаем окном приложения. */
    private fun appWindow(id: Int): Boolean = runCatching {
        val w = windows.firstOrNull { it.id == id } ?: return@runCatching true
        w.type == AccessibilityWindowInfo.TYPE_APPLICATION
    }.getOrDefault(true)

    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { if (instance === this) instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    private var home: String? = null

    private fun homePackage(): String? {
        home?.let { return it }
        val ri = packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
        )
        return ri?.activityInfo?.packageName?.also { home = it }
    }

    companion object {
        @Volatile var instance: TapGuardService? = null
            private set

        /** Время последнего нажатия в лаунчере или смены окна (uptimeMillis). */
        @Volatile var lastLauncherEventAt = 0L

        /** Последнее такое событие — для строки статуса в настройках. */
        @Volatile var lastEvent: String = ""

        /** Последнее нажатие лаунчера, которое НЕ отменило тап (клик по самой странице и т.п.) — для настроек. */
        @Volatile var lastSkipped: String = ""

        /** Включена ли служба в «Специальных возможностях» (даже если ещё не подключилась). */
        fun enabled(ctx: Context): Boolean {
            val me = ComponentName(ctx, TapGuardService::class.java).flattenToString()
            val list = android.provider.Settings.Secure.getString(
                ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            return list.split(':').any { it.equals(me, ignoreCase = true) }
        }
    }
}
