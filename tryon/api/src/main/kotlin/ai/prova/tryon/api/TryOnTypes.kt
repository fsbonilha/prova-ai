package ai.prova.tryon.api

/** Stable identifier of a provider adapter, e.g. "pixelapi" or "fake". Stored in Room. */
@JvmInline
value class ProviderId(val value: String) {
    init {
        require(value.isNotBlank()) { "ProviderId must not be blank" }
    }

    override fun toString(): String = value
}

/**
 * Opaque job handle returned by a provider. Saved so polling can resume after the app
 * restarts instead of submitting (and paying) again.
 */
@JvmInline
value class ProviderJobHandle(val value: String) {
    init {
        require(value.isNotBlank()) { "ProviderJobHandle must not be blank" }
    }

    override fun toString(): String = value
}

enum class GarmentCategory { TOP, BOTTOM, DRESS, OUTERWEAR }

enum class CompletionMode {
    /** [TryOnProvider.submit] returns [SubmitResult.Completed]. */
    SYNC,

    /** [TryOnProvider.submit] returns [SubmitResult.Accepted]; poll [TryOnProvider.status]. */
    POLL,
}

enum class QualityPreset { FAST, BALANCED, QUALITY }

/**
 * Image bytes held in memory. [toString] never prints the bytes (CLAUDE.md: never log
 * image bytes).
 */
class ImageInput(bytes: ByteArray, val mimeType: String) {
    private val data: ByteArray = bytes.copyOf()

    val sizeBytes: Int get() = data.size

    /** Returns a copy, so callers can't change the image after it was created. */
    fun bytes(): ByteArray = data.copyOf()

    override fun equals(other: Any?): Boolean =
        other is ImageInput && mimeType == other.mimeType && data.contentEquals(other.data)

    override fun hashCode(): Int = 31 * mimeType.hashCode() + data.contentHashCode()

    override fun toString(): String = "ImageInput(mimeType=$mimeType, sizeBytes=$sizeBytes)"
}

/** A generated result image. Same privacy rules as [ImageInput]. */
class ImageOutput(bytes: ByteArray, val mimeType: String) {
    private val data: ByteArray = bytes.copyOf()

    val sizeBytes: Int get() = data.size

    fun bytes(): ByteArray = data.copyOf()

    override fun equals(other: Any?): Boolean =
        other is ImageOutput && mimeType == other.mimeType && data.contentEquals(other.data)

    override fun hashCode(): Int = 31 * mimeType.hashCode() + data.contentHashCode()

    override fun toString(): String = "ImageOutput(mimeType=$mimeType, sizeBytes=$sizeBytes)"
}

data class GarmentInput(val image: ImageInput, val category: GarmentCategory)

data class TryOnOptions(
    /** Longest side of the result in pixels, or null for the provider default. */
    val maxResolution: Int? = null,
    val quality: QualityPreset = QualityPreset.BALANCED,
    val seed: Long? = null,
)

data class TryOnRequest(
    /** Our job id; adapters send it as an idempotency key when the vendor supports one. */
    val requestId: String,
    val person: ImageInput,
    /** One garment in v1; top + bottom in v1.1. */
    val garments: List<GarmentInput>,
    val options: TryOnOptions = TryOnOptions(),
) {
    init {
        require(requestId.isNotBlank()) { "requestId must not be blank" }
        require(garments.isNotEmpty()) { "at least one garment is required" }
    }
}

data class ProviderCapabilities(
    val categories: Set<GarmentCategory>,
    val maxGarmentsPerCall: Int,
    val completion: CompletionMode,
    val maxInputBytes: Long,
    val maxOutputResolution: Int,
    val acceptsWornGarmentPhotos: Boolean,
) {
    /** True if this provider can handle [request] in a single call. */
    fun supports(request: TryOnRequest): Boolean =
        request.garments.size <= maxGarmentsPerCall &&
            categories.containsAll(request.garments.mapTo(mutableSetOf()) { it.category })
}

sealed interface SubmitResult {
    data class Accepted(val handle: ProviderJobHandle) : SubmitResult
    data class Completed(val result: ImageOutput, val costUnits: Double? = null) : SubmitResult
}

sealed interface ProviderJobState {
    data object Pending : ProviderJobState
    data class Succeeded(val result: ImageOutput, val costUnits: Double?) : ProviderJobState
    data class Failed(val error: TryOnError) : ProviderJobState
}

sealed interface CredentialCheck {
    data object Valid : CredentialCheck

    /** The key was rejected by the provider. */
    data object Invalid : CredentialCheck

    /** The key could not be checked (offline, provider down, ...). */
    data class Unverified(val error: TryOnError) : CredentialCheck
}

/** Every adapter maps vendor errors onto this closed set. */
enum class TryOnError {
    INVALID_PERSON_IMAGE,
    INVALID_GARMENT_IMAGE,
    UNSUPPORTED_CATEGORY,
    CONTENT_BLOCKED,
    QUOTA_EXCEEDED,
    RATE_LIMITED,
    AUTH_FAILED,
    TIMEOUT,
    PROVIDER_UNAVAILABLE,
    NETWORK_OFFLINE,
    UNKNOWN,
}

/** Thrown by [TryOnProvider.submit] and [TryOnProvider.status] when a call fails. */
class TryOnException(
    val error: TryOnError,
    message: String = error.name,
    cause: Throwable? = null,
) : Exception(message, cause)
