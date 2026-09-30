package com.example.simulator

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Standalone UI fixture. It never imports or invokes AutoRide code. */
class TaxiSimulatorActivity : Activity() {
    private val petra get() = packageName == "com.example.mockpetra"
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var page: LinearLayout
    private var price = "3.50"
    private var eta = "3"
    private var pickup = "University Street"
    private var destination = "City Mall"
    private var stops = ""
    private var delayMs = 0L
    private var arabicNavigation = false
    private var screen = "editor"
    private var generation = 0
    private var accepted = 0
    private var rejected = 0
    private var navigated = 0
    private var lastAction = "NONE"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setPadding(0, 32, 0, 32)
        val state = savedInstanceState
        if (state != null) {
            price = state.getString("price", price); eta = state.getString("eta", eta)
            pickup = state.getString("pickup", pickup); destination = state.getString("destination", destination)
            stops = state.getString("stops", stops); delayMs = state.getLong("delay_ms")
            arabicNavigation = state.getBoolean("arabic_navigation")
            screen = state.getString("screen", screen)
            accepted = state.getInt("accepted"); rejected = state.getInt("rejected")
            navigated = state.getInt("navigated"); lastAction = state.getString("last_action", lastAction)
        } else {
            loadIntent(intent)
        }
        when (screen) {
            "offer" -> showOffer()
            "trip" -> showTrip()
            else -> showEditor()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent); loadIntent(intent)
        if (screen == "offer") showOffer() else showEditor()
    }

    private fun loadIntent(intent: Intent) {
        price = intent.getStringExtra("price") ?: price
        eta = intent.getStringExtra("eta") ?: eta
        pickup = intent.getStringExtra("pickup") ?: pickup
        destination = intent.getStringExtra("destination") ?: destination
        stops = intent.getStringExtra("stops") ?: stops
        delayMs = intent.getLongExtra("delay_ms", 0L).coerceIn(0L, 10000L)
        arabicNavigation = intent.getBooleanExtra("arabic_navigation", false)
        screen = if (intent.getBooleanExtra("offer", false)) "offer" else "editor"
    }

    private fun column(idName: String? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(16, 6, 16, 6)
        if (idName != null) id = resource(idName)
        layoutParams = LinearLayout.LayoutParams(-1, -2)
    }

    private fun resource(name: String): Int = resources.getIdentifier(name, "id", packageName)

    private fun text(parent: LinearLayout, value: String, idName: String? = null): TextView = TextView(this).apply {
        text = value; textSize = 17f
        if (idName != null) id = resource(idName)
        setPadding(0, 4, 0, 4)
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private fun button(parent: LinearLayout, value: String, idName: String? = null, action: () -> Unit) {
        parent.addView(Button(this).apply {
            text = value
            if (idName != null) id = resource(idName)
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun newPage() {
        generation++
        handler.removeCallbacksAndMessages(null)
        page = column()
        setContentView(ScrollView(this).apply { addView(page) })
    }

    private fun stats() {
        text(page, "Clicks: accepted=$accepted rejected=$rejected navigated=$navigated last=$lastAction")
    }

    private fun showEditor() {
        screen = "editor"; newPage()
        text(page, if (petra) "Petra simulator" else "Jeeny simulator")
        fun input(label: String, value: String): EditText {
            text(page, label)
            return EditText(this).apply { setText(value); setSingleLine(true); page.addView(this) }
        }
        val p = input("Fare (JOD)", price)
        val t = input("ETA (minutes)", eta)
        val from = input("Pickup", pickup)
        val to = input("Destination", destination)
        val via = input("Stops (one per semicolon)", stops)
        val delay = input("Partial card delay (ms)", delayMs.toString())
        button(page, "Present offer") {
            price = p.text.toString(); eta = t.text.toString()
            pickup = from.text.toString(); destination = to.text.toString(); stops = via.text.toString()
            delayMs = (delay.text.toString().toLongOrNull() ?: 0L).coerceIn(0L, 10000L)
            showOffer()
        }
        button(page, if (arabicNavigation) "Navigation language: Arabic" else "Navigation language: English") {
            price = p.text.toString(); eta = t.text.toString()
            pickup = from.text.toString(); destination = to.text.toString(); stops = via.text.toString()
            delayMs = (delay.text.toString().toLongOrNull() ?: 0L).coerceIn(0L, 10000L)
            arabicNavigation = !arabicNavigation; showEditor()
        }
        stats()
    }

    private fun showOffer() {
        screen = "offer"; newPage()
        val card = column(if (petra) "accept_reject_layout" else null)
        page.addView(card)
        val fare = text(card, if (petra) "$price JOD" else "Estimated fare $price JOD", if (petra) "estimated_trip_price" else null)
        val time = text(card, "$eta minutes", if (petra) "estimated_time_to_pick_up" else null)
        val locations = column(if (petra) "location_details_card_view" else null)
        card.addView(locations)
        val from = column(); locations.addView(from)
        if (!petra) text(from, "").contentDescription = "pick up icon"
        text(from, pickup, if (petra) "pick_up_location_title_text" else null)
        val via = column(if (petra) "stop_points_recycler" else null); locations.addView(via)
        stops.split(';').filter { it.isNotBlank() }.forEach { text(via, it.trim()) }
        val to = column(if (petra) "drop_off_content_layout" else null); locations.addView(to)
        if (!petra) text(to, "").contentDescription = "destination icon"
        text(to, destination, if (petra) "drop_off_location_title_label" else null)
        button(card, if (petra) "Accept" else "Accept offer", "accept_button") {
            accepted++; record("ACCEPT"); showTrip()
        }
        button(card, "Reject", "reject_button") {
            rejected++; record("REJECT"); screen = "rejected"; newPage()
            text(page, "Offer dismissed"); controls(); stats()
        }
        if (delayMs > 0) {
            fare.visibility = View.GONE; time.visibility = View.GONE
            val token = generation
            handler.postDelayed({
                if (generation == token && screen == "offer") {
                    fare.visibility = View.VISIBLE; time.visibility = View.VISIBLE
                }
            }, delayMs)
        }
        controls(); stats()
    }

    private fun controls() {
        button(page, "Same order update") { delayMs = 0L; showOffer() }
        button(page, "Different new order") {
            price = "%.2f".format(java.util.Locale.US, (price.toDoubleOrNull() ?: 3.5) + 0.25)
            delayMs = 0L; showOffer()
        }
        button(page, "Configure values") { showEditor() }
    }

    private fun showTrip() {
        screen = "trip"; newPage()
        text(page, "Active trip")
        if (petra) {
            text(page, "Cancel trip", "cancel_trip_card")
            text(page, "Trip help", "trip_help_layout")
        }
        button(page, if (petra) {
            if (arabicNavigation) "التنقل باستخدام جوجل" else "Navigate With google"
        } else {
            if (arabicNavigation) "عرض الاتجاهات" else "Directions"
        }, "navigate_with_google_button") {
            navigated++; record("NAVIGATE"); showTrip()
        }
        controls(); stats()
    }

    private fun record(action: String) {
        lastAction = action
        Log.i("TAXI_SIM", "$action price=$price eta=$eta accepted=$accepted rejected=$rejected navigated=$navigated")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("price", price); outState.putString("eta", eta)
        outState.putString("pickup", pickup); outState.putString("destination", destination)
        outState.putString("stops", stops); outState.putLong("delay_ms", delayMs)
        outState.putBoolean("arabic_navigation", arabicNavigation); outState.putString("screen", screen)
        outState.putInt("accepted", accepted); outState.putInt("rejected", rejected)
        outState.putInt("navigated", navigated); outState.putString("last_action", lastAction)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
