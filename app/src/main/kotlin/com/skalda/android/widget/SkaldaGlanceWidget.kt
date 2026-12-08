package com.skalda.android.widget

import android.content.Context
import android.content.Intent
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.skalda.android.MainActivity
import com.skalda.core.designsystem.R as DsR

class SkaldaGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appTitle = context.getString(DsR.string.app_name)
        val quickNoteLabel = context.getString(DsR.string.widget_quick_note)
        provideContent {
            GlanceTheme {
                Column(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .cornerRadius(24.dp)
                        .background(GlanceTheme.colors.surface)
                        .padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = appTitle,
                        style = TextStyle(fontWeight = FontWeight.Bold, color = GlanceTheme.colors.onSurface)
                    )
                    Spacer(GlanceModifier.height(8.dp))
                    Box(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .cornerRadius(16.dp)
                            .background(GlanceTheme.colors.primaryContainer)
                            .padding(10.dp)
                            .clickable(actionStartActivity(Intent(context, MainActivity::class.java)))
                    ) {
                        Text(
                            text = quickNoteLabel,
                            style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer)
                        )
                    }
                }
            }
        }
    }
}

class SkaldaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SkaldaGlanceWidget()
}
