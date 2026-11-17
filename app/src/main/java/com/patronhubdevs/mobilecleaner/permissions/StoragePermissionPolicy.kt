package com.patronhubdevs.mobilecleaner.permissions

enum class MediaAccessLevel { FULL, PARTIAL, NONE }

enum class MediaKind { IMAGES, VIDEO, AUDIO, OTHER_FILES }

enum class DeleteStrategy {
    /** API 26-28: ContentResolver.delete works with WRITE_EXTERNAL_STORAGE. */
    DIRECT,

    /** API 29: RecoverableSecurityException yields a per-item consent dialog. */
    RECOVERABLE_EXCEPTION,

    /** API 30+: MediaStore.createDeleteRequest shows one batch consent dialog. */
    BATCH_CONSENT_REQUEST,
}

/** Pure, unit-testable rules for which runtime permissions apply to which Android version. */
object StoragePermissionPolicy {
    const val READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
    const val READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES"
    const val READ_MEDIA_VIDEO = "android.permission.READ_MEDIA_VIDEO"
    const val READ_MEDIA_AUDIO = "android.permission.READ_MEDIA_AUDIO"
    const val READ_MEDIA_VISUAL_USER_SELECTED = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"

    fun requestable(sdkInt: Int): List<String> = when {
        sdkInt >= 34 -> listOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_AUDIO, READ_MEDIA_VISUAL_USER_SELECTED)
        sdkInt >= 33 -> listOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_AUDIO)
        else -> listOf(READ_EXTERNAL_STORAGE)
    }

    fun evaluate(sdkInt: Int, granted: Set<String>): MediaAccessLevel {
        if (sdkInt < 33) {
            return if (READ_EXTERNAL_STORAGE in granted) MediaAccessLevel.FULL else MediaAccessLevel.NONE
        }
        val full = setOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_AUDIO)
        if (granted.containsAll(full)) return MediaAccessLevel.FULL
        val any = granted.any { it in full } || (sdkInt >= 34 && READ_MEDIA_VISUAL_USER_SELECTED in granted)
        return if (any) MediaAccessLevel.PARTIAL else MediaAccessLevel.NONE
    }

    fun deleteStrategy(sdkInt: Int): DeleteStrategy = when {
        sdkInt >= 30 -> DeleteStrategy.BATCH_CONSENT_REQUEST
        sdkInt == 29 -> DeleteStrategy.RECOVERABLE_EXCEPTION
        else -> DeleteStrategy.DIRECT
    }

    /**
     * Whether a collection exists for this Android version at all. Non-media files are only listed
     * through MediaStore below Android 13; later they are reached through SAF folders instead.
     */
    fun isCollectionApplicable(sdkInt: Int, kind: MediaKind): Boolean =
        kind != MediaKind.OTHER_FILES || sdkInt < 33

    /** Whether the granted permissions allow reading [kind]. Missing permission => not scanned. */
    fun canReadCollection(sdkInt: Int, kind: MediaKind, granted: Set<String>): Boolean {
        if (!isCollectionApplicable(sdkInt, kind)) return false
        if (sdkInt < 33) return READ_EXTERNAL_STORAGE in granted
        val partial = sdkInt >= 34 && READ_MEDIA_VISUAL_USER_SELECTED in granted
        return when (kind) {
            MediaKind.IMAGES -> READ_MEDIA_IMAGES in granted || partial
            MediaKind.VIDEO -> READ_MEDIA_VIDEO in granted || partial
            MediaKind.AUDIO -> READ_MEDIA_AUDIO in granted
            MediaKind.OTHER_FILES -> false
        }
    }

    /** True when a SecurityException from MediaStore means "ask the user", not "permanently denied". */
    fun securityExceptionMeansConsent(sdkInt: Int): Boolean = deleteStrategy(sdkInt) != DeleteStrategy.DIRECT
}
