package com.mrfeng.kivotoschat

import android.content.Context
import android.graphics.Rect
import android.view.*
import android.webkit.WebView
import android.widget.*

/** Keep the browser attached to one window parent for both inline and enlarged layouts. */
internal class InlinePanelAnchor(context:Context,val browser:WebView):View(context),ViewTreeObserver.OnPreDrawListener{
    private val surface=object:FrameLayout(context){
        override fun dispatchTouchEvent(event:MotionEvent):Boolean{
            if(foldedConsole&&!expanded)return false
            if(!expanded&&event.actionMasked==MotionEvent.ACTION_DOWN&&clipBounds?.contains(event.x.toInt(),event.y.toInt())==false)return false
            return super.dispatchTouchEvent(event)
        }
    }
    private val shell=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;isFocusableInTouchMode=true}
    private val bar=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
    private val caption=TextView(context)
    private val divider=View(context)
    private val contentHost=FrameLayout(context)
    private val loadingBox=LinearLayout(context).apply{
        orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;visibility=GONE
    }
    private val loadingSpinner=ProgressBar(context)
    private val loadingLabel=TextView(context).apply{
        text="正在加载插件界面…";gravity=Gravity.CENTER
    }
    private var surfaceColor=android.graphics.Color.TRANSPARENT
    var foldedConsole=false
        set(value){field=value;update()}
    private val close=Button(context).apply{text="关闭";background=null}
    private var owner:FrameLayout?=null
    private var expanded=false
    private var loading=false
    private var previous:View?=null
    var onClose:()->Unit={}
    private val origin=IntArray(2)
    private val position=IntArray(2)
    private val clip=Rect()
    init{
        close.setOnClickListener{onClose()};surface.setOnClickListener{if(expanded)onClose()}
        surface.addView(shell,FrameLayout.LayoutParams(-1,-1))
        val pad=(12*resources.displayMetrics.density).toInt()
        bar.setPadding(pad,0,pad,0)
        bar.addView(caption,LinearLayout.LayoutParams(0,-2,1f));bar.addView(close)
        shell.addView(bar,LinearLayout.LayoutParams(-1,-2));bar.visibility=GONE
        shell.addView(divider,LinearLayout.LayoutParams(-1,1));divider.visibility=GONE
        loadingLabel.setPadding(pad,pad,pad,0)
        loadingBox.addView(loadingSpinner,LinearLayout.LayoutParams(-2,-2))
        loadingBox.addView(loadingLabel,LinearLayout.LayoutParams(-2,-2))
        contentHost.addView(browser,FrameLayout.LayoutParams(-1,-1))
        contentHost.addView(loadingBox,FrameLayout.LayoutParams(-1,-1))
        shell.addView(contentHost,LinearLayout.LayoutParams(-1,0,1f))
    }
    override fun onAttachedToWindow(){super.onAttachedToWindow()
        val root=rootView.findViewById<FrameLayout>(android.R.id.content)?:return
        owner=root;root.addView(surface,FrameLayout.LayoutParams(1,1));viewTreeObserver.addOnPreDrawListener(this)
    }
    override fun onDetachedFromWindow(){
        if(viewTreeObserver.isAlive)viewTreeObserver.removeOnPreDrawListener(this)
        owner?.removeView(surface);owner=null;super.onDetachedFromWindow()
    }
    private var measuredViewport=false
    private val viewport=Rect()
    fun viewport(x:Int,y:Int,w:Int,h:Int){measuredViewport=true;viewport.set(x,y,x+w,y+h);update()}
    fun release(){if(viewTreeObserver.isAlive)viewTreeObserver.removeOnPreDrawListener(this);owner?.removeView(surface);owner=null;contentHost.removeView(browser);browser.destroy()}
    fun setPanelColors(bg:Int,text:Int,line:Int,accent:Int){
        surfaceColor=bg;bar.setBackgroundColor(bg);caption.setTextColor(text)
        divider.setBackgroundColor(line);close.setTextColor(accent)
        loadingBox.setBackgroundColor(bg);loadingLabel.setTextColor(text)
        surface.setBackgroundColor(if(expanded)bg else android.graphics.Color.TRANSPARENT)
    }
    fun setLoading(value:Boolean){
        loading=value
        loadingBox.visibility=if(expanded&&loading)VISIBLE else GONE
    }
    fun showPanel(open:Boolean,title:String){
        if(open==expanded){
            if(open&&title.isNotEmpty())caption.text=title.take(100)
            return
        }
        expanded=open;bar.visibility=if(open)VISIBLE else GONE;divider.visibility=bar.visibility
        loadingBox.visibility=if(open&&loading)VISIBLE else GONE
        if(open){previous=rootView.findFocus();caption.text=title.take(100);surface.bringToFront();close.requestFocus()}
        else{previous?.requestFocus();previous=null}
        surface.setBackgroundColor(if(open)surfaceColor else android.graphics.Color.TRANSPARENT);update()
    }
    private fun update(){
        val root=owner?:return
        root.getLocationInWindow(origin);getLocationInWindow(position)
        val parked=foldedConsole&&!expanded
        val w=if(expanded||parked)maxOf(root.width,360) else width
        val h=if(expanded||parked)maxOf(root.height,360) else height
        val visible=expanded||(getLocalVisibleRect(clip)&&(!measuredViewport||clip.intersect(viewport.left-position[0],viewport.top-position[1],viewport.right-position[0],viewport.bottom-position[1])))
        surface.visibility=if(visible||parked)VISIBLE else INVISIBLE
        surface.alpha=if(parked)0f else 1f
        surface.clipBounds=when{expanded->null;parked->Rect(0,0,0,0);else->clip}
        surface.translationX=if(expanded||parked)0f else (position[0]-origin[0]).toFloat()
        surface.translationY=if(expanded||parked)0f else (position[1]-origin[1]).toFloat()
        val lp=surface.layoutParams
        if(lp!=null&&(lp.width!=w||lp.height!=h)){lp.width=w;lp.height=h;surface.layoutParams=lp}
        val inset=if(expanded) androidx.core.view.ViewCompat.getRootWindowInsets(root)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout() or androidx.core.view.WindowInsetsCompat.Type.ime()) else null
        val l=inset?.left?:0;val t=inset?.top?:0;val r=inset?.right?:0;val b=inset?.bottom?:0
        if(surface.paddingLeft!=l||surface.paddingTop!=t||surface.paddingRight!=r||surface.paddingBottom!=b)surface.setPadding(l,t,r,b)
    }
    override fun onPreDraw():Boolean{update();return true}
}
