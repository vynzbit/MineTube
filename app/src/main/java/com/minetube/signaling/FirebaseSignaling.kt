package com.minetube.signaling

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener

/**
 * Minimal Firebase Realtime Database signaling: the two phones exchange the full offer/answer SDP
 * through a `rooms/{code}` node, so they only need to share a short room code (or reuse a saved
 * one) instead of copy/pasting the big SDP blob.
 *
 * Non-trickle: the SDP already contains all ICE candidates (we gather before publishing), so a room
 * is just { offer, answer }.
 */
object FirebaseSignaling {

    private const val TAG = "MineTube/Signal"
    private const val APP_NAME = "minetube"

    private var db: FirebaseDatabase? = null
    private val active = mutableListOf<Pair<DatabaseReference, ValueEventListener>>()

    /** Returns true if Firebase is configured and initialised. */
    fun ensureInit(context: Context): Boolean {
        if (!SignalingConfig.isConfigured()) return false
        if (db != null) return true
        return try {
            val options = FirebaseOptions.Builder()
                .setApiKey(SignalingConfig.API_KEY)
                .setApplicationId(SignalingConfig.APP_ID)
                .setProjectId(SignalingConfig.PROJECT_ID)
                .setDatabaseUrl(SignalingConfig.DATABASE_URL)
                .build()
            val app = try {
                FirebaseApp.getInstance(APP_NAME)
            } catch (e: IllegalStateException) {
                FirebaseApp.initializeApp(context.applicationContext, options, APP_NAME)
            }
            db = FirebaseDatabase.getInstance(app)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Firebase init failed", t)
            false
        }
    }

    val isReady: Boolean get() = db != null

    private fun room(code: String): DatabaseReference = db!!.getReference("rooms").child(code)

    /** Sharer: publish the offer (clearing any stale answer) and wait for the viewer's answer. */
    fun publishOfferAndAwaitAnswer(
        code: String,
        offerSdp: String,
        onAnswer: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val r = room(code)
        r.child("answer").removeValue()
        r.child("offer").setValue(offerSdp)
            .addOnFailureListener { onError(it.message ?: "Could not reach the room") }
        val answerRef = r.child("answer")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val answer = snapshot.getValue(String::class.java)
                if (!answer.isNullOrBlank()) {
                    answerRef.removeEventListener(this)
                    onAnswer(answer)
                }
            }
            override fun onCancelled(error: DatabaseError) { onError(error.message) }
        }
        answerRef.addValueEventListener(listener)
        active.add(answerRef to listener)
    }

    /** Viewer: wait for the offer to appear, build the answer, and publish it. */
    fun awaitOfferAndPublishAnswer(
        code: String,
        buildAnswer: (offerSdp: String, publish: (String) -> Unit) -> Unit,
        onError: (String) -> Unit,
    ) {
        val r = room(code)
        val offerRef = r.child("offer")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val offer = snapshot.getValue(String::class.java)
                if (!offer.isNullOrBlank()) {
                    offerRef.removeEventListener(this)
                    buildAnswer(offer) { answerSdp -> r.child("answer").setValue(answerSdp) }
                }
            }
            override fun onCancelled(error: DatabaseError) { onError(error.message) }
        }
        offerRef.addValueEventListener(listener)
        active.add(offerRef to listener)
    }

    /** Detach listeners; optionally delete the room node. */
    fun close(code: String?, removeRoom: Boolean) {
        active.forEach { (ref, l) -> try { ref.removeEventListener(l) } catch (_: Throwable) {} }
        active.clear()
        if (removeRoom && code != null && db != null) {
            try { room(code).removeValue() } catch (_: Throwable) {}
        }
    }
}
