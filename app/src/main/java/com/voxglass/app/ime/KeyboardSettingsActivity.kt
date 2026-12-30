package com.voxglass.app.ime

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.voxglass.app.MainActivity

/**
 * Trampoline activity invoked by Android System IME Settings so users always land directly inside
 * VoxGlass's styled Arctic Frosted Glass KeyboardSettingsScreen.
 */
class KeyboardSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val open = Intent(this, MainActivity::class.java).apply {
            action = VoxGlassImeService.ACTION_OPEN_KEYBOARD_SETTINGS
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(open)
        finish()
    }
}
