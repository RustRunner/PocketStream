package com.pocketstream.app.util

import android.text.Editable
import android.text.TextWatcher
import android.widget.TextView

/**
 * Convenience for the common "do something after text changes" listener.
 * Replaces the boilerplate `addTextChangedListener(object : TextWatcher { ... })`
 * pattern when only `afterTextChanged` is needed.
 */
fun TextView.bindAfterTextChanged(block: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            block(s?.toString().orEmpty())
        }
    })
}
