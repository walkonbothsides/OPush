package com.coloros.mcs

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.basic.DropdownImpl
import io.github.suqi8.coui.kmp.basic.DropdownItem
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.ListPopupColumn
import io.github.suqi8.coui.kmp.basic.PopupPositionProvider
import io.github.suqi8.coui.kmp.overlay.OverlayListPopup
import java.util.function.IntConsumer

/** Anchored COUI 17 action popup; ReleaseLogs remains the sole owner of all action callbacks. */
@Composable
internal fun ConsoleLogMoreMenu(action:IntConsumer) {
    var open by remember { mutableStateOf(false) }
    val labels=listOf(R.string.c17_log_options,R.string.c17_more_raw,
        R.string.c17_more_export_text,R.string.c17_more_export_diagnostics,R.string.c17_more_clear)
    val icons=listOf(COUIIcons.Tune,COUIIcons.File,COUIIcons.Download,
        COUIIcons.FileDownloads,COUIIcons.Delete)
    Box {
        IconButton(onClick={open=true}) {
            Icon(COUIIcons.More,stringResource(R.string.c17_more))
        }
        // OverlayListPopup anchors to its parent Box, renders in the root Scaffold, and uses
        // the real COUI popup material supplied by the host (including opaque fallback).
        OverlayListPopup(show=open,alignment=PopupPositionProvider.Align.End,
            onDismissRequest={open=false},minWidth=208.dp,maxHeight=324.dp) {
            ListPopupColumn {
                labels.forEachIndexed { index,label ->
                    key(index) {
                        val item=DropdownItem(text=stringResource(label),alert=index==4,
                            icon={modifier:Modifier -> Icon(icons[index],null,modifier=modifier)})
                        DropdownImpl(item=item,optionSize=labels.size,isSelected=false,index=index,
                            reserveIconSlot=true,onSelectedIndexChange={
                                if(open){open=false;action.accept(index)}
                            })
                    }
                }
            }
        }
    }
}
