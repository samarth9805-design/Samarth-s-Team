package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.service.IncomingCallController

class IncomingCallActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DECLINE_CALL) return
        val pairCode = intent.getStringExtra(EXTRA_PAIR_CODE)
        val eventId = intent.getStringExtra(EXTRA_EVENT_ID)
        IncomingCallController.declineOrHangUp(
            context = context.applicationContext,
            pairCodeOverride = pairCode,
            eventIdOverride = eventId,
        )
    }

    companion object {
        const val ACTION_DECLINE_CALL = "com.example.action.DECLINE_INCOMING_CALL"
        const val EXTRA_PAIR_CODE = "extra_pair_code"
        const val EXTRA_EVENT_ID = "extra_event_id"
    }
}
