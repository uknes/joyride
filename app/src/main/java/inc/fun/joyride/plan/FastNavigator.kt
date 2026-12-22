package inc.`fun`.joyride.plan

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import inc.`fun`.joyride.skydive.SkydiveForeground
import inc.`fun`.joyride.skydive.SkydiveWindows

/** Fresh, bounded accessibility read; no coordinate guesses or stale node handles. */
internal object FastNavigator {
    data class Screen(val window:Int,val app:String,val labels:List<String>,val scrollable:Boolean) {
        fun context() = org.json.JSONObject().put("app",app).put("visible_navigation_labels",org.json.JSONArray(labels)).put("scrollable",scrollable).toString()
    }
    private data class Tree(val screen:Screen,val nodes:List<AccessibilityNodeInfo>)
    private fun labels(node:AccessibilityNodeInfo)=listOfNotNull(node.text?.toString(),node.contentDescription?.toString()).map{it.trim()}.filter{DirectSafety.safeLabel(it)}.distinct()
    private fun scan(service:SkydiveWindows):Tree?=runCatching {
        require(SkydiveForeground.active==null)
        val target=requireNotNull(service.target())
        require(DirectSafety.safePackage(target.app))
        val root=requireNotNull(service.rootInActiveWindow)
        require(root.windowId==target.id && root.packageName?.toString()==target.app)
        val nodes=mutableListOf<AccessibilityNodeInfo>()
        val queue=ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while(queue.isNotEmpty()) {
            require(nodes.size<600)
            val node=queue.removeFirst()
            require(!node.isPassword)
            require(!listOfNotNull(node.text,node.contentDescription).any{DirectSafety.blockedScreenLabel(it.toString())})
            nodes.add(node)
            require(queue.size+nodes.size+node.childCount<=600)
            for(i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        val buttons=nodes.filter{it.isVisibleToUser && it.isEnabled && it.isClickable && !it.isEditable}.flatMap(::labels).distinct().take(60)
        val scroll=nodes.any{it.isVisibleToUser && it.isEnabled && it.isScrollable}
        Tree(Screen(target.id,target.app,buttons,scroll),nodes)
    }.getOrNull()
    fun observe():Screen?=SkydiveWindows.instance?.let(::scan)?.screen
    fun execute(cmd:Phone.Command,words:String,expected:Screen?):Boolean=runCatching {
        val service=requireNotNull(SkydiveWindows.instance)
        val tree=requireNotNull(scan(service))
        if(expected!=null) require(tree.screen==expected)
        if(cmd.action=="type") {
            val field=tree.nodes.filter{it.isFocused && it.isEditable && it.isEnabled && it.isVisibleToUser}.single()
            require(field.refresh() && !field.isPassword && field.isEditable && field.isFocused &&
                (field.inputType and InputType.TYPE_MASK_CLASS)==InputType.TYPE_CLASS_TEXT &&
                (field.inputType and InputType.TYPE_MASK_VARIATION) in setOf(InputType.TYPE_TEXT_VARIATION_NORMAL,InputType.TYPE_TEXT_VARIATION_FILTER,InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE))
            require(service.target()?.let{it.id==tree.screen.window && it.app==tree.screen.app}==true)
            return@runCatching field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,cmd.value)
            })
        }
        if(cmd.action=="back") return@runCatching service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        val available=tree.nodes.filter{it.isVisibleToUser && it.isEnabled && !it.isPassword && !it.isEditable}
        val match=when(cmd.action) {
            "tap" -> {
                require(DirectSafety.mayTap(cmd.value,words))
                available.filter{it.isClickable && labels(it).any{label->label.equals(cmd.value,true)}}.single()
            }
            "scroll" -> {
                val list=available.filter{it.isScrollable}.map{node->val b=Rect();node.getBoundsInScreen(b); node to b.width().toLong()*b.height()}
                val best=list.maxByOrNull{it.second}?:error("No scrollable view")
                require(list.count{it.second==best.second}==1)
                best.first
            }
            else -> error("Not a navigation command")
        }
        require(match.refresh() && match.isVisibleToUser && match.isEnabled && !match.isPassword)
        require(service.target()?.let{it.id==tree.screen.window && it.app==tree.screen.app}==true)
        if(cmd.action=="tap") require(labels(match).any{it.equals(cmd.value,true)})
        match.performAction(when(cmd.action) {
            "tap"->AccessibilityNodeInfo.ACTION_CLICK
            else->if(cmd.value=="up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        })
    }.getOrDefault(false)
}
