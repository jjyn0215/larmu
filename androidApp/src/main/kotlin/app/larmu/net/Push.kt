package app.larmu.net

import android.content.Context
import app.larmu.client.ApiResult
import app.larmu.client.newIdempotencyKey
import app.larmu.shared.protocol.DeviceUpdate
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * FCM as the app uses it (I2): this installation is registered by its Firebase installation ID (firebase-messaging 25.1+,
 * `register()`/`onRegistered` — the registration-token API is deprecated, m3 "FID 재검토") and only while signed in.
 */
interface PushChannel {
    /** Signed in: register, and keep the registration fresh from now on (rotation comes back through `onRegistered`). */
    fun start()

    /** Signed out: unregister; nothing reaches this installation any more. */
    fun stop()
}

/** [PushChannel] over the Firebase SDK; without a Firebase configuration (no google-services.json in the build) it does nothing. */
class FirebasePushChannel(context: Context) : PushChannel {
    private val context = context.applicationContext
    private fun messaging(): FirebaseMessaging? = if (FirebaseApp.getApps(context).isEmpty()) null else FirebaseMessaging.getInstance()

    override fun start() {
        val m = messaging() ?: return
        m.isAutoInitEnabled = true
        m.register()
    }

    override fun stop() {
        val m = messaging() ?: return
        m.isAutoInitEnabled = false
        m.unregister()
    }
}

/**
 * This installation's FCM address (its FID) and whether the signed-in account's device row has it (I2). The address goes to the
 * server as the device's `pushToken` (`PATCH /devices/{id}`; the server's FCM send takes an FID in that field during Firebase's
 * migration — switching the send to `fid` is the server's change). Uploaded once per (account, device, FID); a rotation or a
 * new sign-in uploads again; not uploaded, it is tried again when the app comes back or its connection does (MainActivity), and
 * by WorkManager once there is a network after FCM's callback ([AccountSyncWorker]).
 */
class PushRegistration(context: Context, private val network: AndroidNetwork.Graph, private val channel: PushChannel) {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val uploading = Mutex()

    /** The FID FCM last gave this installation, if any. */
    val address: String? get() = prefs.getString(FID, null)

    /**
     * `onRegistered` (FCM's worker thread): the first registration, a refresh or a rotation. Uploaded before it returns, within
     * [PushReceiver.BUDGET]; otherwise WorkManager does it once there is a network (I2 review M1).
     */
    fun registered(fid: String) {
        prefs.edit().putString(FID, fid).commit()
        val done = runBlocking { withTimeoutOrNull(PushReceiver.BUDGET) { upload() } } ?: false
        if (!done && network.store.session.value != null) AccountSyncWorker.enqueue(context, fetch = false)
    }

    /** Signed in (or back in the app signed in): registered with FCM, and the address uploaded if the server lacks it. */
    fun start() {
        if (network.store.session.value == null) return
        runCatching { channel.start() }
        network.scope.launch { upload() }
    }

    /** The account ended here: unregistered; the next account uploads its own. */
    fun stop() {
        runCatching { channel.stop() }
        prefs.edit().remove(UPLOADED).commit()
    }

    /** Sends the address to the signed-in account's device row unless it has it already. True when it has it now. */
    suspend fun upload(): Boolean = uploading.withLock {
        val s = network.store.session.value ?: return false
        val fid = address ?: return false
        val mark = "${s.userId}:${s.deviceId}:$fid"
        if (prefs.getString(UPLOADED, null) == mark) return true
        val r = network.api.updateDevice(s.deviceId, DeviceUpdate(pushToken = fid), newIdempotencyKey()) { d -> network.ledger.serverReceive(s.userId, d.deviceId, d.alarmEnabled) }
        if (r !is ApiResult.Ok || network.store.session.value?.userId != s.userId) return false
        prefs.edit().putString(UPLOADED, mark).commit()
        true
    }

    private companion object {
        const val FILE = "larmu.push"
        const val FID = "fid"
        const val UPLOADED = "uploaded"
    }
}

/**
 * The signed-in account's membership epoch per group, as the server last said it (`GroupDto.membershipEpoch`): what a message
 * for a group is validated against (PRD 7.3: 탈퇴/재가입 격리; a group not listed is not mine). In the app's preferences, per
 * account; a full group list replaces it.
 */
class MembershipEpochs(context: Context) : Memberships {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @Synchronized override fun epochs(userId: String): Map<String, Long> = prefs.getString(userId, null)?.let { text ->
        runCatching { Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content.toLong() } }.getOrNull()
    }.orEmpty()

    /** All of the account's groups (a full list): the ones not in it are left. */
    @Synchronized fun replace(userId: String, epochs: Map<String, Long>) = write(userId, epochs)

    /** All of the account's groups as a full list says them: their epochs, and their names for the alarms list (I3-5). */
    @Synchronized override fun replaceGroups(userId: String, groups: List<app.larmu.shared.protocol.GroupDto>) {
        write(userId, groups.associate { it.groupId to it.membershipEpoch })
        prefs.edit().putString(namesKey(userId), kotlinx.serialization.json.JsonObject(groups.associate { it.groupId to JsonPrimitive(it.name) }).toString()).commit()
    }

    /** The account's groups' names as the server last said them (empty before the first list). */
    @Synchronized override fun names(userId: String): Map<String, String> = prefs.getString(namesKey(userId), null)?.let { text ->
        runCatching { Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content } }.getOrNull()
    }.orEmpty()

    private fun namesKey(userId: String) = "$userId:names"

    /** One group read again. */
    @Synchronized override fun put(userId: String, groupId: String, epoch: Long) = write(userId, epochs(userId) + (groupId to epoch))

    @Synchronized override fun clear(userId: String) { prefs.edit().remove(userId).remove(namesKey(userId)).commit() }

    private fun write(userId: String, epochs: Map<String, Long>) {
        prefs.edit().putString(userId, kotlinx.serialization.json.JsonObject(epochs.mapValues { JsonPrimitive(it.value.toString()) }).toString()).commit()
    }

    private companion object {
        const val FILE = "larmu.memberships"
    }
}

/** FCM's entry (I2): data messages to [PushReceiver], a new or rotated FID to [PushRegistration]. Thin on purpose. */
class LarmuMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        AndroidNetwork.get(this).receiver.onMessage(message.data)
    }

    override fun onRegistered(installationId: String) {
        AndroidNetwork.get(this).push.registered(installationId)
    }

    /** FCM dropped messages waiting for this install (I2 review Low 5): what they said is read over REST. */
    override fun onDeletedMessages() {
        AndroidNetwork.get(this).receiver.onDeleted()
    }
}
