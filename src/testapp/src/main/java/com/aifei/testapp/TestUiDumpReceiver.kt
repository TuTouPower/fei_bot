package com.aifei.testapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class TestUiDumpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!BroadcastAuthorization.isAuthorized(context, intent, ACTION_DUMP_UI)) return
        val file = File(context.filesDir, "ui.json")
        val activity = TestActivityTracker.current?.get()
        if (activity == null) {
            file.writeText("[]")
            return
        }
        val nodes = JSONArray()
        dump(activity.window.decorView, nodes)
        file.writeText(nodes.toString())
    }

    private fun dump(view: View, nodes: JSONArray) {
        if (view.visibility != View.VISIBLE || view.width == 0 || view.height == 0) return

        val text = (view as? TextView)?.text?.toString().orEmpty()
        val hint = (view as? EditText)?.hint?.toString().orEmpty()
        val description = view.contentDescription?.toString().orEmpty()
        val clickable = view.isClickable
        val editable = view is EditText
        val checked = (view as? CompoundButton)?.isChecked
        if (text.isNotBlank() || description.isNotBlank() || clickable || editable) {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            val node = JSONObject()
                .put("text", text)
                .put("desc", description)
                .put("hint", hint)
                .put("class", view.javaClass.simpleName)
                .put("clickable", clickable)
                .put("editable", editable)
                .put("left", location[0])
                .put("top", location[1])
                .put("right", location[0] + view.width)
                .put("bottom", location[1] + view.height)
            if (checked != null) node.put("checked", checked)
            nodes.put(node)
        }

        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                dump(view.getChildAt(index), nodes)
            }
        }
    }

    companion object {
        const val ACTION_DUMP_UI = "com.aifei.testapp.action.DUMP_UI"
    }
}
