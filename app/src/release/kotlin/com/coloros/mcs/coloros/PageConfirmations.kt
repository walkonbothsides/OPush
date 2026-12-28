package com.coloros.mcs.coloros

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import com.coloros.mcs.LocalPaintedRoute
import com.coloros.mcs.R
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.overlay.OverlayDialog

/** One confirmation per host, painted only by the live route (never by both transition layers). */
internal class PageConfirmations {
    private class Request(val route:String,val title:String,val summary:String?,val accept:String,val action:Runnable)
    private var request by mutableStateOf<Request?>(null)
    private var open by mutableStateOf(false)
    fun show(route:String,title:String,summary:String?,accept:String,action:Runnable) {
        if(open)return
        request=Request(route,title,summary,accept,action)
        open=true
    }
    fun leave(){ open=false; request=null }
    @Composable fun Render(){
        val r=request?:return
        if(LocalPaintedRoute.current!=r.route)return
        fun dismiss(confirmed:Boolean){
            if(!open || request!==r)return
            open=false
            if(confirmed)r.action.run()
        }
        OverlayDialog(show=open,title=r.title,summary=r.summary,
            onDismissRequest={dismiss(false)},onDismissFinished={if(request===r && !open)request=null}){
            DialogButtonBar(
                negative=DialogButtonBarAction(text=stringResource(android.R.string.cancel),onClick={dismiss(false)}),
                positive=DialogButtonBarAction(text=r.accept,onClick={dismiss(true)}))
        }
    }
}
internal val LocalPageConfirmations=staticCompositionLocalOf<PageConfirmations?> { null }
