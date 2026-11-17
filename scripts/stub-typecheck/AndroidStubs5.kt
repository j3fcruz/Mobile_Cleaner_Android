package android.app
import android.content.IntentSender
class PendingIntent { val intentSender: IntentSender get() = IntentSender() }
class RemoteAction { val actionIntent: PendingIntent get() = PendingIntent() }
open class RecoverableSecurityException : SecurityException() { val userAction: RemoteAction get() = RemoteAction() }
