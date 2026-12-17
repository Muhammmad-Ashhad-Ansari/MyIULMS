package com.example.myiulms.ui.calendar

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.runtime.Composable
import com.example.myiulms.ui.components.MyIulmsDropdownMenuItem

/** Top-bar overflow entry, reachable from every tab. */
@Composable
fun AcademicCalendarOverflowItem(onDismissMenu: () -> Unit) {
    val calendar = LocalAcademicCalendarState.current
    MyIulmsDropdownMenuItem(
        text = "Academic calendar",
        leadingIcon = Icons.Rounded.CalendarMonth,
        onClick = {
            onDismissMenu()
            calendar.open()
        }
    )
}
