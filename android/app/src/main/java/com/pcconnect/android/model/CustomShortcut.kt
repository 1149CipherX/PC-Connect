package com.pcconnect.android.model

import java.util.UUID

/** A user-customizable or built-in Windows keyboard shortcut macro. */
data class CustomShortcut(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val keyCode: Int,
    val keyName: String,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
    val meta: Boolean = false,
) {
    fun comboDisplay(): String = buildList {
        if (ctrl) add("Ctrl")
        if (alt) add("Alt")
        if (shift) add("Shift")
        if (meta) add("Win")
        add(keyName)
    }.joinToString("+")
}

data class VirtualKeySpec(
    val label: String,
    val vkCode: Int,
)

object WindowsKeyCatalog {
    val functionKeys: List<VirtualKeySpec> = (1..12).map { index ->
        VirtualKeySpec(label = "F$index", vkCode = 0x70 + (index - 1))
    }

    val mediaAndSystemKeys: List<VirtualKeySpec> = listOf(
        VirtualKeySpec("Mute", 0xAD),
        VirtualKeySpec("Vol-", 0xAE),
        VirtualKeySpec("Vol+", 0xAF),
        VirtualKeySpec("Play/Pause", 0xB3),
        VirtualKeySpec("Prev", 0xB1),
        VirtualKeySpec("Next", 0xB0),
        VirtualKeySpec("PrtSc", 0x2C),
        VirtualKeySpec("Home", 0x24),
        VirtualKeySpec("End", 0x23),
        VirtualKeySpec("PgUp", 0x21),
        VirtualKeySpec("PgDn", 0x22),
        VirtualKeySpec("Ins", 0x2D),
        VirtualKeySpec("Space", 0x20),
    )

    val pickableKeysForShortcut: List<VirtualKeySpec> = buildList {
        addAll(functionKeys)
        add(VirtualKeySpec("Tab", 0x09))
        add(VirtualKeySpec("Esc", 0x1B))
        add(VirtualKeySpec("Enter", 0x0D))
        add(VirtualKeySpec("Space", 0x20))
        add(VirtualKeySpec("Del", 0x2E))
        add(VirtualKeySpec("Bksp", 0x08))
        add(VirtualKeySpec("PrtSc", 0x2C))
        add(VirtualKeySpec("Home", 0x24))
        add(VirtualKeySpec("End", 0x23))
        add(VirtualKeySpec("Left", 0x25))
        add(VirtualKeySpec("Up", 0x26))
        add(VirtualKeySpec("Right", 0x27))
        add(VirtualKeySpec("Down", 0x28))
        for (ch in 'A'..'Z') {
            add(VirtualKeySpec(ch.toString(), ch.code))
        }
        for (ch in '0'..'9') {
            add(VirtualKeySpec(ch.toString(), ch.code))
        }
    }

    val defaultCustomShortcuts: List<CustomShortcut> = listOf(
        CustomShortcut(id = "builtin-alt-f4", label = "Close App", keyCode = 0x73, keyName = "F4", alt = true),
        CustomShortcut(id = "builtin-alt-tab", label = "Switch Window", keyCode = 0x09, keyName = "Tab", alt = true),
        CustomShortcut(id = "builtin-win-d", label = "Show Desktop", keyCode = 0x44, keyName = "D", meta = true),
        CustomShortcut(id = "builtin-task-mgr", label = "Task Mgr", keyCode = 0x1B, keyName = "Esc", ctrl = true, shift = true),
        CustomShortcut(id = "builtin-snip", label = "Screenshot", keyCode = 0x53, keyName = "S", shift = true, meta = true),
        CustomShortcut(id = "builtin-refresh", label = "Refresh F5", keyCode = 0x74, keyName = "F5"),
        CustomShortcut(id = "builtin-rename", label = "Rename F2", keyCode = 0x71, keyName = "F2"),
        CustomShortcut(id = "builtin-fullscreen", label = "Full F11", keyCode = 0x7A, keyName = "F11"),
        CustomShortcut(id = "builtin-lock-pc", label = "Lock PC", keyCode = 0x4C, keyName = "L", meta = true),
    )
}
