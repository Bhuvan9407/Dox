package com.bhuvan.dox.util

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import java.text.DateFormat
import java.util.Date

fun formatFileSize(context: Context, bytes: Long): String =
    Formatter.formatShortFileSize(context, bytes)

fun formatDateTime(millis: Long): String =
    if (millis <= 0) "Unknown"
    else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

fun formatRelative(millis: Long): String =
    DateUtils.getRelativeTimeSpanString(
        millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
    ).toString()
