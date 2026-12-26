package tv.onibi.app

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

/** Keep the draft in IDs so filtering, scrolling and duplicate labels cannot change the wrong item. */
internal fun Activity.categoryDialog(scope: String,groups: List<XtreamGroup>,saved: ()->Unit) {
    val items=groups.filter { it.id!=null && LiveSelection.available(it.name) }.distinctBy { it.id }
    if (items.isEmpty()) {
        Toast.makeText(this,"Refresh the channel list to discover categories.",Toast.LENGTH_LONG).show()
        return
    }
    val selection=LiveSelection.current(this,scope)
    fun checked(rules: LiveSelection)=items.mapNotNullTo(linkedSetOf()) { group ->
        group.id?.takeIf { rules.groupEnabled(group.name,it) }
    }
    val selected=checked(selection)
    val style=TvStyle(this)
    val body=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL
        setPadding(style.dp(20),0,style.dp(20),0)
    }
    val search=EditText(this).apply {
        setSingleLine()
        hint="Filter categories"
        isSaveEnabled=false
    }
    val count=TextView(this)
    val list=ListView(this).apply {
        choiceMode=ListView.CHOICE_MODE_MULTIPLE
        isSaveEnabled=false
    }
    body.addView(search,LinearLayout.LayoutParams(-1,-2))
    body.addView(count,LinearLayout.LayoutParams(-1,-2))
    body.addView(list,LinearLayout.LayoutParams(-1,(resources.displayMetrics.heightPixels*0.39f).toInt()))
    val guard=RemoteGuard()
    val dialog=AlertDialog.Builder(this).setTitle("Manage categories").setView(body)
        .setNegativeButton("Cancel",null).setNeutralButton("Reset defaults",null)
        .setPositiveButton("Save and refresh",null).create()
    var shown=items
    fun updateCount() {
        count.text="${selected.size} of ${items.size} enabled   ·   Right for Save"
    }
    fun redraw() {
        val term=searchText(search.text.toString())
        shown=items.filter { term in searchText(it.name) }
        list.clearChoices()
        list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_multiple_choice,shown.map { it.name })
        shown.forEachIndexed { i,item -> if (item.id in selected) list.setItemChecked(i,true) }
        updateCount()
    }
    list.setOnItemClickListener { _,_,position,_ ->
        val id=shown[position].id ?: return@setOnItemClickListener
        if (list.isItemChecked(position)) selected.add(id) else selected.remove(id)
        updateCount()
    }
    search.addTextChangedListener(object:TextWatcher {
        override fun onTextChanged(s: CharSequence?,start: Int,before: Int,count: Int) = redraw()
        override fun beforeTextChanged(s: CharSequence?,start: Int,count: Int,after: Int) {}
        override fun afterTextChanged(s: Editable?) {}
    })
    dialog.setOnKeyListener { d,key,event ->
        if (key==KeyEvent.KEYCODE_DPAD_RIGHT && list.hasFocus()) {
            if (event.action==KeyEvent.ACTION_DOWN) dialog.getButton(DialogInterface.BUTTON_POSITIVE).requestFocus()
            true
        } else guard.onKey(d,key,event)
    }
    redraw()
    dialog.show()
    var defaults=false
    dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
        defaults=true
        selected.clear()
        selected.addAll(checked(LiveSelection()))
        search.setText("")
        redraw()
        list.requestFocus()
    }
    dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
        if (selected.isEmpty()) {
            count.text="Choose at least one live category."
            return@setOnClickListener
        }
        dialog.dismiss()
        if (selection.save(this,scope,items,selected,defaults)) saved()
    }
    list.requestFocus()
}
