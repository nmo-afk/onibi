package tv.onibi.app

import android.content.DialogInterface
import android.view.KeyEvent

/** A held key that opened a dialog must not click the first item on release. */
internal class RemoteGuard : DialogInterface.OnKeyListener {
    private var armed: Int? = null
    override fun onKey(dialog: DialogInterface,keyCode: Int,event: KeyEvent): Boolean {
        if (keyCode !in keys) return false
        if (event.action==KeyEvent.ACTION_DOWN) {
            if (event.repeatCount>0) return true
            armed = keyCode
            return false
        }
        val ignore = armed!=keyCode || event.isCanceled
        armed = null
        return ignore
    }
    private companion object {
        val keys = setOf(KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A,KeyEvent.KEYCODE_MENU)
    }
}
