package com.aislingheart.komorebi.search.semantic

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import com.aislingheart.komorebi.data.repository.SettingsRepository
import com.aislingheart.komorebi.search.IndexProgressBus
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.math.sqrt

data class PhotoResultItem(
    val id: Long,
    val contentUri: String,
    val displayName: String,
    val bucketName: String,
    val dateTaken: Long,
)

data class PhotoSyncStats(
    val deviceTotal: Int = 0,
    val targetCount: Int = 0,
    val newlyIndexed: Int = 0,
    val totalIndexed: Int = 0,
    val migratedFromLegacy: Boolean = false,
    val durationMs: Long = 0L,
)

object PhotoSemanticEngine {

    const val MODEL_VERSION = 2
    const val MODEL_NAME = "ML Kit Neural Vision + OCR (400+ concepts)"

    private const val EMBEDDING_DIM = 256
    private const val CONCEPT_SLOTS = 192
    private const val HASH_SLOTS_START = 192
    private const val HASH_SLOTS_COUNT = 60 // 192..251
    private const val VISUAL_SLOT_START = 252 // 252..255
    private const val BATCH_SAVE_SIZE = 20
    private const val LABEL_CONFIDENCE_THRESHOLD = 0.45f

    private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9]+")

    private val MONTH_NAMES = arrayOf(
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december",
    )

    /**
     * Curated semantic concept clusters linking ML Kit's 400+ neural labels with everyday
     * natural-language search terms. Each entry maps a canonical concept anchor to its
     * synonyms, hyponyms, and closely related visual concepts.
     */
    private val CONCEPT_CLUSTERS: List<Pair<String, List<String>>> = listOf(
        // Animals & pets
        "dog" to listOf("puppy", "puppies", "hound", "canine", "pet", "terrier", "retriever", "bulldog", "poodle", "husky", "corgi", "labrador", "beagle", "shepherd", "pooch", "doggy", "mammal", "animal"),
        "cat" to listOf("kitten", "kittens", "feline", "kitty", "tabby", "pet", "whiskers", "mammal", "animal"),
        "bird" to listOf("eagle", "owl", "duck", "swan", "pigeon", "parrot", "seagull", "crow", "sparrow", "feather", "wing", "wildlife", "animal"),
        "horse" to listOf("pony", "equine", "mare", "stallion", "animal", "mammal"),
        "fish" to listOf("aquarium", "koi", "goldfish", "marine", "underwater", "sea", "animal"),
        "wildlife" to listOf("deer", "bear", "fox", "squirrel", "rabbit", "bunny", "butterfly", "insect", "bee", "zoo", "animal", "nature"),
        "pet" to listOf("dog", "cat", "puppy", "kitten", "animal", "companion"),

        // Food & drink
        "coffee" to listOf("latte", "espresso", "cappuccino", "mocha", "americano", "macchiato", "cafe", "barista", "mug", "cup", "caffeine", "coffeehouse", "drink", "beverage"),
        "tea" to listOf("matcha", "chai", "teacup", "teapot", "drink", "beverage", "cafe"),
        "drink" to listOf("beverage", "coffee", "tea", "cocktail", "wine", "beer", "juice", "smoothie", "soda", "bottle", "glass", "cup", "mug", "bar", "pub"),
        "food" to listOf("meal", "dish", "cuisine", "lunch", "dinner", "breakfast", "brunch", "snack", "plate", "bowl", "eating", "dining", "restaurant", "tableware", "fast food", "ingredient", "delicious"),
        "pizza" to listOf("slice", "pepperoni", "cheese", "italian", "food", "meal", "dinner", "lunch", "fast food"),
        "burger" to listOf("hamburger", "cheeseburger", "sandwich", "fries", "fast food", "food", "meal", "lunch", "dinner"),
        "dessert" to listOf("cake", "pastry", "cookie", "donut", "doughnut", "ice cream", "gelato", "chocolate", "sweet", "bakery", "cupcake", "pie", "brownie", "food"),
        "fruit" to listOf("apple", "banana", "orange", "strawberry", "berry", "berries", "mango", "grape", "watermelon", "peach", "lemon", "produce", "food"),
        "sushi" to listOf("ramen", "noodle", "noodles", "pasta", "salad", "steak", "taco", "curry", "soup", "rice", "dumpling", "food", "meal"),
        "restaurant" to listOf("dining", "cafe", "bistro", "bakery", "menu", "table", "food", "meal"),

        // Receipts, documents, text & screens
        "receipt" to listOf("bill", "invoice", "order", "ticket", "boarding", "payment", "tax", "subtotal", "total", "price", "checkout", "purchase", "document", "paper", "text"),
        "document" to listOf("paper", "page", "pdf", "letter", "form", "contract", "certificate", "passport", "license", "card", "note", "notes", "handwriting", "book", "magazine", "text", "receipt"),
        "screenshot" to listOf("screen", "meme", "chat", "message", "messages", "dm", "tweet", "post", "app", "ui", "browser", "webpage", "website", "phone", "mobile", "text"),
        "text" to listOf("font", "word", "words", "letter", "writing", "caption", "sign", "signage", "label", "document", "screenshot", "note"),
        "code" to listOf("programming", "terminal", "laptop", "computer", "monitor", "keyboard", "software", "developer", "screen", "desk", "tech"),
        "whiteboard" to listOf("slide", "slides", "presentation", "diagram", "chart", "graph", "chalkboard", "lecture", "classroom", "notes"),
        "book" to listOf("novel", "library", "reading", "bookshelf", "notebook", "journal", "diary", "paper", "document"),

        // Vehicles & transportation
        "car" to listOf("vehicle", "automobile", "sedan", "suv", "truck", "pickup", "van", "coupe", "convertible", "taxi", "cab", "driving", "road", "highway", "parking", "wheel", "tire", "automotive"),
        "vehicle" to listOf("car", "truck", "bus", "van", "motorcycle", "bicycle", "train", "airplane", "boat", "transport", "transportation"),
        "bicycle" to listOf("bike", "cycling", "cyclist", "biking", "mtb", "scooter", "motorcycle", "motorbike", "vespa", "vehicle"),
        "train" to listOf("subway", "metro", "rail", "railway", "tram", "station", "locomotive", "transit", "commute", "vehicle"),
        "airplane" to listOf("plane", "flight", "airport", "jet", "aviation", "wing", "aircraft", "runway", "travel", "vehicle"),
        "boat" to listOf("ship", "yacht", "ferry", "kayak", "canoe", "sail", "sailboat", "harbor", "marina", "water", "vehicle"),

        // Nature, landscapes & weather
        "beach" to listOf("ocean", "sea", "shore", "coast", "coastline", "sand", "waves", "surf", "surfing", "water", "tropical", "island", "seaside", "vacation"),
        "water" to listOf("ocean", "sea", "lake", "river", "pond", "waterfall", "stream", "creek", "pool", "swimming", "waves", "reflection", "beach"),
        "mountain" to listOf("mountains", "hike", "hiking", "trail", "peak", "summit", "hill", "valley", "cliff", "canyon", "alps", "rock", "highland", "outdoor", "nature"),
        "forest" to listOf("woods", "woodland", "tree", "trees", "jungle", "park", "garden", "leaves", "foliage", "plant", "plants", "botanical", "green", "nature"),
        "plant" to listOf("tree", "flower", "leaf", "leaves", "grass", "houseplant", "succulent", "garden", "forest", "green", "nature"),
        "flower" to listOf("flowers", "floral", "rose", "tulip", "blossom", "bloom", "bouquet", "petal", "daisy", "sunflower", "plant", "garden"),
        "sunset" to listOf("sunrise", "dusk", "dawn", "twilight", "golden", "horizon", "afterglow", "sky", "clouds", "orange", "warm"),
        "sky" to listOf("cloud", "clouds", "cloudy", "blue", "weather", "sun", "sunlight", "sunshine", "rainbow", "storm", "rain", "fog", "mist"),
        "snow" to listOf("winter", "ice", "frost", "ski", "skiing", "snowboard", "cold", "glacier", "white", "mountain"),
        "nature" to listOf("outdoor", "outdoors", "landscape", "scenery", "wilderness", "forest", "mountain", "beach", "park", "tree", "plant"),

        // People, portraits & fashion
        "person" to listOf("people", "human", "selfie", "portrait", "face", "friends", "friend", "family", "group", "crowd", "smile", "smiling", "man", "woman", "child", "kid", "baby", "couple", "wedding", "party"),
        "portrait" to listOf("selfie", "face", "headshot", "person", "smile", "close"),
        "clothing" to listOf("fashion", "outfit", "dress", "shirt", "jacket", "coat", "jeans", "pants", "shoes", "sneakers", "hat", "glasses", "sunglasses", "watch", "jewelry", "bag", "backpack"),

        // Places, architecture & indoor
        "city" to listOf("urban", "street", "downtown", "skyline", "building", "buildings", "skyscraper", "architecture", "bridge", "tower", "nightlife", "neon", "metropolis", "town"),
        "building" to listOf("architecture", "house", "home", "skyscraper", "tower", "church", "temple", "castle", "bridge", "city", "urban"),
        "room" to listOf("indoor", "interior", "home", "house", "apartment", "bedroom", "kitchen", "bathroom", "office", "desk", "furniture", "couch", "sofa", "bed", "chair", "table", "lamp"),
        "furniture" to listOf("chair", "table", "desk", "sofa", "couch", "bed", "shelf", "cabinet", "room", "interior"),
        "electronics" to listOf("phone", "smartphone", "laptop", "computer", "tablet", "monitor", "camera", "headphones", "keyboard", "gadget", "device", "tech"),

        // Activities, culture & lighting
        "music" to listOf("concert", "stage", "guitar", "piano", "band", "festival", "instrument", "microphone", "audio", "headphones", "singer"),
        "sport" to listOf("sports", "gym", "fitness", "workout", "running", "jogging", "soccer", "football", "basketball", "tennis", "golf", "swimming", "stadium", "ball", "athlete"),
        "art" to listOf("painting", "drawing", "sketch", "sculpture", "museum", "gallery", "mural", "graffiti", "design", "craft", "illustration", "poster"),
        "party" to listOf("celebration", "birthday", "wedding", "festival", "fireworks", "balloons", "cake", "friends", "event"),
        "travel" to listOf("vacation", "trip", "holiday", "tourist", "hotel", "resort", "luggage", "suitcase", "landmark", "monument", "adventure", "passport"),
        "night" to listOf("dark", "evening", "midnight", "moon", "stars", "starry", "astronomy", "fireworks", "neon", "lights", "nightlife"),
        "bright" to listOf("sunny", "daylight", "light", "white", "clean", "minimal"),
        "warm" to listOf("red", "orange", "yellow", "gold", "amber", "autumn", "sunset"),
        "blue" to listOf("cyan", "azure", "navy", "sky", "ocean", "water"),
        "green" to listOf("emerald", "forest", "grass", "leaf", "nature", "plant"),

        // Seasons
        "spring" to listOf("blossom", "bloom", "april", "may", "march"),
        "summer" to listOf("sunny", "beach", "vacation", "june", "july", "august"),
        "autumn" to listOf("fall", "foliage", "september", "october", "november"),
        "winter" to listOf("snow", "cold", "december", "january", "february"),
    )

    private val CANONICAL_INDEX: Map<String, Int>
    private val SYNONYM_TO_CANONICALS: Map<String, Set<String>>

    init {
        val idxMap = LinkedHashMap<String, Int>(CONCEPT_CLUSTERS.size)
        val synMap = HashMap<String, MutableSet<String>>(512)

        CONCEPT_CLUSTERS.forEachIndexed { idx, (canonical, synonyms) ->
            if (idx < CONCEPT_SLOTS) {
                idxMap[canonical] = idx
            }
            synMap.getOrPut(canonical) { LinkedHashSet() }.add(canonical)
            for (syn in synonyms) {
                val lowerSyn = syn.lowercase(Locale.ROOT).trim()
                if (lowerSyn.isNotEmpty()) {
                    synMap.getOrPut(lowerSyn) { LinkedHashSet() }.add(canonical)
                    // Also index individual words inside multi-word synonyms (e.g. "ice cream", "fast food")
                    val parts = lowerSyn.split(' ')
                    if (parts.size > 1) {
                        for (part in parts) {
                            if (part.length >= 3) {
                                synMap.getOrPut(part) { LinkedHashSet() }.add(canonical)
                            }
                        }
                    }
                }
            }
        }
        CANONICAL_INDEX = idxMap
        SYNONYM_TO_CANONICALS = synMap
    }

    private data class CachedPhotoVector(
        val item: PhotoResultItem,
        val vector: FloatArray,
        val ocrLower: String,
        val tagsLower: String,
        val nameLower: String,
        val bucketLower: String,
        val hayLower: String,
    )

    @Volatile
    private var cachedPhotos: List<CachedPhotoVector>? = null

    fun invalidateCache() {
        cachedPhotos = null
    }

    fun hasCustomMobileClipModel(context: Context): Boolean {
        val dir = File(context.filesDir, "models")
        return File(dir, "mobileclip_image.tflite").exists() && File(dir, "mobileclip_text.tflite").exists()
    }

    suspend fun getIndexedCount(context: Context): Int = withContext(Dispatchers.IO) {
        cachedPhotos?.let { return@withContext it.size }
        runCatching { PhotoIndexDatabase.getInstance(context).photoIndexDao().count() }.getOrDefault(0)
    }

    /**
     * Fast count of all photos currently registered in MediaStore on the device.
     */
    suspend fun getDevicePhotoCount(context: Context): Int = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                null,
                null,
                null,
            )?.use { it.count } ?: 0
        } catch (_: SecurityException) {
            0
        } catch (_: Exception) {
            0
        }
    }

    suspend fun clearIndex(context: Context) = withContext(Dispatchers.IO) {
        PhotoIndexDatabase.getInstance(context).photoIndexDao().clearAll()
        invalidateCache()
    }

    /**
     * Synchronizes device photos using ML Kit on-device Neural Image Labeling (400+ classes)
     * + ML Kit OCR + metadata + 256-dim synonym-expanded semantic vectors.
     *
     * Respects [SettingsRepository.getPhotoIndexLimit] (`0` = ALL photos on device) unless
     * [maxPhotosOverride] is provided, auto-migrates legacy v1 RGB-only rows, persists
     * incrementally every 20 photos, and emits live per-photo progress to [IndexProgressBus].
     */
    suspend fun syncPhotos(
        context: Context,
        maxPhotosOverride: Int? = null,
        forceFullRebuild: Boolean = false,
        maxNewInRun: Int = Int.MAX_VALUE,
        pruneOutsideWindow: Boolean = true,
    ): PhotoSyncStats = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val appContext = context.applicationContext
        val repo = SettingsRepository(appContext)
        val dao = PhotoIndexDatabase.getInstance(appContext).photoIndexDao()

        IndexProgressBus.start(
            domainId = IndexProgressBus.DOMAIN_PHOTOS,
            total = 0,
            statusText = "Checking photo library…",
        )

        var migratedFromLegacy = false
        var deviceTotal = 0
        var targetCount = 0
        var newlyIndexed = 0
        var processed = 0
        var totalToProcess = 0
        var finalStatus = "Sync complete"

        var labeler: ImageLabeler? = null
        var recognizer: TextRecognizer? = null

        try {
            // Auto-migrate legacy v1 RGB-only embeddings to v2 Neural Vision + OCR
            val storedVersion = repo.getInt(SettingsRepository.KEY_PHOTO_MODEL_VERSION, 0)
            if (storedVersion < MODEL_VERSION) {
                dao.clearAll()
                invalidateCache()
                repo.putInt(SettingsRepository.KEY_PHOTO_MODEL_VERSION, MODEL_VERSION)
                migratedFromLegacy = true
            } else if (forceFullRebuild) {
                dao.clearAll()
                invalidateCache()
            }

            val configuredLimit = maxPhotosOverride ?: repo.getPhotoIndexLimit()
            val effectiveLimit = if (configuredLimit <= 0) Int.MAX_VALUE else configuredLimit

            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_MODIFIED,
            )

            val targetItems = ArrayList<PhotoResultItem>(256)
            try {
                appContext.contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    "${MediaStore.Images.Media.DATE_MODIFIED} DESC",
                )?.use { cursor ->
                    deviceTotal = cursor.count
                    val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                    val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                    val bucketIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                    val dateTakenIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                    val dateModIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)

                    while (cursor.moveToNext() && targetItems.size < effectiveLimit) {
                        if ((targetItems.size and 0xFF) == 0) {
                            coroutineContext.ensureActive()
                        }
                        val id = cursor.getLong(idIdx)
                        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                        val rawTaken = cursor.getLong(dateTakenIdx)
                        val resolvedDate = if (rawTaken > 0L) {
                            rawTaken
                        } else if (dateModIdx != -1) {
                            cursor.getLong(dateModIdx) * 1000L
                        } else {
                            0L
                        }
                        targetItems.add(
                            PhotoResultItem(
                                id = id,
                                contentUri = uri.toString(),
                                displayName = cursor.getString(nameIdx) ?: "Photo",
                                bucketName = cursor.getString(bucketIdx) ?: "",
                                dateTaken = resolvedDate,
                            ),
                        )
                    }
                }
            } catch (_: SecurityException) {
                finalStatus = "Photo permission required"
                return@withContext PhotoSyncStats(
                    deviceTotal = 0,
                    targetCount = 0,
                    newlyIndexed = 0,
                    totalIndexed = runCatching { dao.count() }.getOrDefault(0),
                    migratedFromLegacy = migratedFromLegacy,
                    durationMs = System.currentTimeMillis() - startMs,
                )
            }

            targetCount = targetItems.size
            val targetIdSet = targetItems.mapTo(HashSet(targetItems.size)) { it.id }
            var existingIds = dao.getAllIds().toHashSet()

            // Prune deleted or out-of-window photos when performing a window-bounded or full sync
            if (pruneOutsideWindow && existingIds.any { it !in targetIdSet }) {
                val kept = dao.getAll().filter { it.mediaId in targetIdSet }
                dao.clearAll()
                for (chunk in kept.chunked(200)) {
                    dao.upsertAll(chunk)
                }
                invalidateCache()
                existingIds = kept.mapTo(HashSet(kept.size)) { it.mediaId }
            }

            val pending = targetItems
                .filter { it.id !in existingIds }
                .take(maxNewInRun)

            totalToProcess = pending.size
            if (pending.isEmpty()) {
                val indexedNow = dao.count()
                processed = indexedNow
                totalToProcess = targetCount.coerceAtLeast(indexedNow)
                finalStatus = "Up to date ($indexedNow photos)"
                return@withContext PhotoSyncStats(
                    deviceTotal = deviceTotal,
                    targetCount = targetCount,
                    newlyIndexed = 0,
                    totalIndexed = indexedNow,
                    migratedFromLegacy = migratedFromLegacy,
                    durationMs = System.currentTimeMillis() - startMs,
                )
            }

            IndexProgressBus.start(
                domainId = IndexProgressBus.DOMAIN_PHOTOS,
                total = totalToProcess,
                statusText = "Starting neural vision on $totalToProcess photos…",
            )

            val labelerOptions = ImageLabelerOptions.Builder()
                .setConfidenceThreshold(LABEL_CONFIDENCE_THRESHOLD)
                .build()
            val activeLabeler = ImageLabeling.getClient(labelerOptions).also { labeler = it }
            val activeRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                .also { recognizer = it }

            val batch = ArrayList<PhotoIndexEntity>(BATCH_SAVE_SIZE)

            for (item in pending) {
                coroutineContext.ensureActive()
                IndexProgressBus.update(
                    domainId = IndexProgressBus.DOMAIN_PHOTOS,
                    processed = processed,
                    total = totalToProcess,
                    statusText = item.displayName,
                )

                val uri = Uri.parse(item.contentUri)
                val bitmap = decodeSampledBitmap(appContext, uri, 384)
                val neuralLabels: List<Pair<String, Float>>
                val ocr: String
                val visualTraits: VisualTraits
                val dateTags = buildDateTags(item.dateTaken)
                val metadataTags = buildMetadataTags(item)
                val vec: FloatArray
                val sceneTagsString: String

                try {
                    neuralLabels = if (bitmap != null) runImageLabeling(activeLabeler, bitmap) else emptyList()
                    ocr = if (bitmap != null) runOcr(activeRecognizer, bitmap) else ""
                    visualTraits = if (bitmap != null) analyzeVisualTraits(bitmap) else VisualTraits()
                    val ocrTags = deriveOcrTags(ocr)

                    val tagParts = LinkedHashSet<String>()
                    for ((labelText, confidence) in neuralLabels) {
                        val formattedConf = String.format(Locale.US, "%.2f", confidence)
                        tagParts.add("$labelText:$formattedConf")
                        tagParts.add(labelText.lowercase(Locale.ROOT))
                        for ((expandedToken, weight) in expandSemanticTokens(labelText)) {
                            if (weight >= 0.7f) tagParts.add(expandedToken)
                        }
                    }
                    tagParts.addAll(visualTraits.tags)
                    tagParts.addAll(dateTags)
                    tagParts.addAll(metadataTags)
                    tagParts.addAll(ocrTags)

                    sceneTagsString = tagParts.joinToString(" ")

                    val textContext = buildString {
                        append(item.bucketName)
                        append(' ')
                        append(item.displayName)
                        if (ocr.isNotBlank()) {
                            append(' ')
                            append(ocr)
                        }
                        if (dateTags.isNotEmpty()) {
                            append(' ')
                            append(dateTags.joinToString(" "))
                        }
                        if (metadataTags.isNotEmpty()) {
                            append(' ')
                            append(metadataTags.joinToString(" "))
                        }
                        if (ocrTags.isNotEmpty()) {
                            append(' ')
                            append(ocrTags.joinToString(" "))
                        }
                        if (visualTraits.tags.isNotEmpty()) {
                            append(' ')
                            append(visualTraits.tags.joinToString(" "))
                        }
                    }

                    vec = encodeSemanticVector(
                        weightedLabels = neuralLabels,
                        textContext = textContext,
                        visualColorR = visualTraits.avgR,
                        visualColorG = visualTraits.avgG,
                        visualColorB = visualTraits.avgB,
                        isPortrait = visualTraits.isPortrait,
                    )
                } finally {
                    bitmap?.recycle()
                }

                batch.add(
                    PhotoIndexEntity(
                        mediaId = item.id,
                        contentUri = item.contentUri,
                        displayName = item.displayName,
                        bucketName = item.bucketName,
                        dateTaken = item.dateTaken,
                        ocrText = ocr,
                        sceneTags = sceneTagsString,
                        embeddingBlob = PhotoIndexEntity.fromFloatArray(vec),
                        indexedAt = System.currentTimeMillis(),
                    ),
                )
                newlyIndexed++
                processed++

                if (batch.size >= BATCH_SAVE_SIZE) {
                    dao.upsertAll(batch)
                    batch.clear()
                    invalidateCache()
                }

                IndexProgressBus.update(
                    domainId = IndexProgressBus.DOMAIN_PHOTOS,
                    processed = processed,
                    total = totalToProcess,
                    statusText = item.displayName,
                )
            }

            if (batch.isNotEmpty()) {
                dao.upsertAll(batch)
                batch.clear()
                invalidateCache()
            }

            finalStatus = "Indexed $newlyIndexed photos"
        } finally {
            labeler?.let { runCatching { it.close() } }
            recognizer?.let { runCatching { it.close() } }
            IndexProgressBus.finish(
                domainId = IndexProgressBus.DOMAIN_PHOTOS,
                processed = processed,
                total = totalToProcess.coerceAtLeast(processed),
                statusText = finalStatus,
            )
        }

        val totalIndexed = runCatching { dao.count() }.getOrDefault(0)
        PhotoSyncStats(
            deviceTotal = deviceTotal,
            targetCount = targetCount,
            newlyIndexed = newlyIndexed,
            totalIndexed = totalIndexed,
            migratedFromLegacy = migratedFromLegacy,
            durationMs = System.currentTimeMillis() - startMs,
        )
    }

    /**
     * Backwards-compatible incremental batch indexer that indexes up to [maxToIndex] new photos
     * without pruning existing indexed rows.
     */
    suspend fun indexBatch(context: Context, maxToIndex: Int = 120): Int =
        syncPhotos(
            context = context,
            maxPhotosOverride = null,
            forceFullRebuild = false,
            maxNewInRun = maxToIndex.coerceAtLeast(1),
            pruneOutsideWindow = false,
        ).newlyIndexed

    private suspend fun getOrLoadCachedPhotos(context: Context): List<CachedPhotoVector> {
        cachedPhotos?.let { return it }
        val dao = PhotoIndexDatabase.getInstance(context).photoIndexDao()
        val indexed = dao.getAll()
        val built = indexed.map { entity ->
            val ocrLower = entity.ocrText.lowercase(Locale.ROOT)
            val tagsLower = entity.sceneTags.lowercase(Locale.ROOT)
            val nameLower = entity.displayName.lowercase(Locale.ROOT)
            val bucketLower = entity.bucketName.lowercase(Locale.ROOT)
            CachedPhotoVector(
                item = PhotoResultItem(
                    id = entity.mediaId,
                    contentUri = entity.contentUri,
                    displayName = entity.displayName,
                    bucketName = entity.bucketName,
                    dateTaken = entity.dateTaken,
                ),
                vector = entity.toFloatArray(),
                ocrLower = ocrLower,
                tagsLower = tagsLower,
                nameLower = nameLower,
                bucketLower = bucketLower,
                hayLower = "$nameLower $bucketLower $ocrLower $tagsLower",
            )
        }
        cachedPhotos = built
        return built
    }

    suspend fun searchSemanticPhotos(
        context: Context,
        query: String,
        limit: Int = 60,
    ): List<PhotoResultItem> = withContext(Dispatchers.IO) {
        val indexed = getOrLoadCachedPhotos(context)
        if (indexed.isEmpty()) return@withContext emptyList()

        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) {
            return@withContext indexed.take(limit).map { it.item }
        }

        val queryVec = encodeTextQuery(q)
        val expandedQueryTerms = expandSemanticTokens(q).keys

        indexed.mapNotNull { entry ->
            val score = scorePhotoMatch(
                query = q,
                queryVec = queryVec,
                expandedQueryTerms = expandedQueryTerms,
                photoVec = entry.vector,
                ocrLower = entry.ocrLower,
                tagsLower = entry.tagsLower,
                hayLower = entry.hayLower,
            )
            if (score < 0.22f) null else entry.item to score
        }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    /**
     * Pure scoring helper combining 256-dim semantic cosine similarity with OCR, neural tag,
     * and canonical-concept overlap boosts.
     */
    fun scorePhotoMatch(
        query: String,
        queryVec: FloatArray,
        expandedQueryTerms: Set<String>,
        photoVec: FloatArray,
        ocrLower: String,
        tagsLower: String,
        hayLower: String,
    ): Float {
        val cos = cosineSimilarity(queryVec, photoVec)
        val rawTerms = query.lowercase(Locale.ROOT)
            .split(TOKEN_SPLIT_REGEX)
            .filter { it.length >= 2 }

        var lexicalBoost = 0f
        for (t in rawTerms) {
            when {
                ocrLower.contains(t) -> lexicalBoost += 0.55f
                tagsLower.contains(t) -> lexicalBoost += 0.45f
                hayLower.contains(t) -> lexicalBoost += 0.30f
            }
        }
        if (lexicalBoost == 0f) {
            for (concept in expandedQueryTerms) {
                if (concept.length >= 3 && tagsLower.contains(concept)) {
                    lexicalBoost += 0.25f
                    break
                }
            }
        }
        return cos + lexicalBoost
    }

    /**
     * Expands natural-language text or ML Kit neural label names into weighted canonical
     * semantic concepts + normalized tokens (e.g. "puppy" -> "dog":1.0, "pet":0.85, "puppy":0.8).
     */
    fun expandSemanticTokens(rawText: String): Map<String, Float> {
        val lower = rawText.lowercase(Locale.ROOT).trim()
        if (lower.isEmpty()) return emptyMap()

        val weights = LinkedHashMap<String, Float>()
        fun addWeight(token: String, weight: Float) {
            val existing = weights[token]
            if (existing == null || weight > existing) {
                weights[token] = weight
            }
        }

        // Exact phrase lookup first (handles "ice cream", "fast food", "dog breed", etc.)
        SYNONYM_TO_CANONICALS[lower]?.forEach { canonical ->
            addWeight(canonical, 1.0f)
        }

        val tokens = lower.split(TOKEN_SPLIT_REGEX).filter { it.length >= 2 }
        for (i in tokens.indices) {
            val tok = tokens[i]
            addWeight(tok, 0.85f)

            // Singularize simple English plurals ("puppies" -> "puppy", "cars" -> "car")
            val singular = simpleSingular(tok)
            if (singular != tok) {
                addWeight(singular, 0.85f)
            }

            // Bigram phrase check
            if (i + 1 < tokens.size) {
                val bigram = "$tok ${tokens[i + 1]}"
                SYNONYM_TO_CANONICALS[bigram]?.forEach { canonical ->
                    addWeight(canonical, 1.0f)
                }
            }

            SYNONYM_TO_CANONICALS[tok]?.forEach { canonical ->
                addWeight(canonical, 1.0f)
            }
            if (singular != tok) {
                SYNONYM_TO_CANONICALS[singular]?.forEach { canonical ->
                    addWeight(canonical, 1.0f)
                }
            }
        }
        return weights
    }

    /**
     * Builds a normalized 256-dim semantic vector from ML Kit neural labels (with confidence
     * scores), OCR/album/date text context, and subtle visual tone attributes.
     */
    fun encodeSemanticVector(
        weightedLabels: List<Pair<String, Float>>,
        textContext: String = "",
        visualColorR: Float = 0f,
        visualColorG: Float = 0f,
        visualColorB: Float = 0f,
        isPortrait: Boolean = false,
    ): FloatArray {
        val vec = FloatArray(EMBEDDING_DIM)

        // 1. High-weight neural vision labels + confidence-weighted canonical expansion
        for ((label, rawConf) in weightedLabels) {
            val conf = rawConf.coerceIn(0.1f, 1.0f)
            val expanded = expandSemanticTokens(label)
            for ((token, relWeight) in expanded) {
                val score = conf * relWeight * 1.8f
                accumulateToken(vec, token, score)
            }
        }

        // 2. OCR, album/bucket, filename, date/season, and visual tags
        if (textContext.isNotBlank()) {
            val expandedContext = expandSemanticTokens(textContext)
            for ((token, relWeight) in expandedContext) {
                val score = relWeight * 0.75f
                accumulateToken(vec, token, score)
            }
        }

        // 3. Subtle visual color & orientation tail (low weight so neural semantics dominate)
        vec[VISUAL_SLOT_START] = visualColorR.coerceIn(0f, 1f) * 0.12f
        vec[VISUAL_SLOT_START + 1] = visualColorG.coerceIn(0f, 1f) * 0.12f
        vec[VISUAL_SLOT_START + 2] = visualColorB.coerceIn(0f, 1f) * 0.12f
        vec[VISUAL_SLOT_START + 3] = if (isPortrait) 0.10f else 0f

        normalize(vec)
        return vec
    }

    /**
     * Encodes a natural-language user search query into the same 256-dim semantic space.
     */
    fun encodeTextQuery(query: String): FloatArray {
        val vec = FloatArray(EMBEDDING_DIM)
        val expanded = expandSemanticTokens(query)
        for ((token, relWeight) in expanded) {
            accumulateToken(vec, token, relWeight * 1.5f)
        }
        normalize(vec)
        return vec
    }

    private fun accumulateToken(vec: FloatArray, token: String, weight: Float) {
        val canonicalIdx = CANONICAL_INDEX[token]
        if (canonicalIdx != null) {
            vec[canonicalIdx] += weight * 1.4f
        }
        // Signed 2-hash feature projection for open-vocabulary ML Kit labels, OCR words & years
        val h1 = token.hashCode()
        val h2 = (token.hashCode() * 31) xor (token.length * 0x9E3779B9L.toInt())
        val bucket1 = HASH_SLOTS_START + ((h1 and 0x7FFFFFFF) % HASH_SLOTS_COUNT)
        val bucket2 = HASH_SLOTS_START + ((h2 and 0x7FFFFFFF) % HASH_SLOTS_COUNT)
        val sign1 = if ((h1 and 1) == 0) 1f else -1f
        val sign2 = if ((h2 and 1) == 0) 1f else -1f
        val hashWeight = weight * 0.45f
        vec[bucket1] += sign1 * hashWeight
        vec[bucket2] += sign2 * hashWeight
    }

    private fun simpleSingular(word: String): String = when {
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 4 && word.endsWith("es") &&
            (word.endsWith("ches") || word.endsWith("shes") || word.endsWith("xes") || word.endsWith("ses")) ->
            word.dropLast(2)
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    private suspend fun runImageLabeling(
        labeler: ImageLabeler,
        bitmap: Bitmap,
    ): List<Pair<String, Float>> = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        labeler.process(image)
            .addOnSuccessListener { labels ->
                val pairs = labels.mapNotNull { label ->
                    val text = label.text.trim()
                    if (text.isNotEmpty()) text to label.confidence else null
                }
                if (cont.isActive) cont.resume(pairs)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(emptyList())
            }
            .addOnCanceledListener {
                if (cont.isActive) cont.resume(emptyList())
            }
    }

    private suspend fun runOcr(
        recognizer: TextRecognizer,
        bitmap: Bitmap,
    ): String = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                if (cont.isActive) cont.resume(visionText.text.take(800))
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume("")
            }
            .addOnCanceledListener {
                if (cont.isActive) cont.resume("")
            }
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri, targetSize: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > targetSize * 2) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    private data class VisualTraits(
        val avgR: Float = 0f,
        val avgG: Float = 0f,
        val avgB: Float = 0f,
        val isPortrait: Boolean = false,
        val tags: List<String> = emptyList(),
    )

    private fun analyzeVisualTraits(bitmap: Bitmap): VisualTraits {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return VisualTraits()

        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var brightSum = 0L
        var count = 0L
        var blueCount = 0L
        var greenCount = 0L
        var warmCount = 0L
        var darkCount = 0L

        val stepX = (w / 20).coerceAtLeast(1)
        val stepY = (h / 20).coerceAtLeast(1)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val px = bitmap.getPixel(x, y)
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                rSum += r
                gSum += g
                bSum += b
                brightSum += lum
                if (b > r + 24 && b > g + 10) blueCount++
                if (g > r + 18 && g > b + 18) greenCount++
                if (r > b + 40 && r > 130) warmCount++
                if (lum < 48) darkCount++
                count++
                x += stepX
            }
            y += stepY
        }

        val c = count.coerceAtLeast(1)
        val avgLum = brightSum / c
        val tags = ArrayList<String>(4)
        if (avgLum < 65 || darkCount * 100 / c > 58) tags.add("night")
        if (avgLum > 205) tags.add("bright")
        if (blueCount * 100 / c > 30) tags.add("blue")
        if (greenCount * 100 / c > 25) tags.add("green")
        if (warmCount * 100 / c > 32) tags.add("warm")

        return VisualTraits(
            avgR = (rSum.toFloat() / c) / 255f,
            avgG = (gSum.toFloat() / c) / 255f,
            avgB = (bSum.toFloat() / c) / 255f,
            isPortrait = h > w * 1.25f,
            tags = tags,
        )
    }

    private fun buildDateTags(dateTakenMs: Long): List<String> {
        if (dateTakenMs <= 0L) return emptyList()
        val cal = Calendar.getInstance().apply { timeInMillis = dateTakenMs }
        val year = cal.get(Calendar.YEAR)
        val monthIdx = cal.get(Calendar.MONTH)
        val tags = ArrayList<String>(4)
        if (year in 1990..2100) {
            tags.add(year.toString())
        }
        if (monthIdx in MONTH_NAMES.indices) {
            tags.add(MONTH_NAMES[monthIdx])
        }
        when (monthIdx) {
            Calendar.MARCH, Calendar.APRIL, Calendar.MAY -> tags.add("spring")
            Calendar.JUNE, Calendar.JULY, Calendar.AUGUST -> tags.add("summer")
            Calendar.SEPTEMBER, Calendar.OCTOBER, Calendar.NOVEMBER -> tags.add("autumn")
            Calendar.DECEMBER, Calendar.JANUARY, Calendar.FEBRUARY -> tags.add("winter")
        }
        return tags
    }

    private fun buildMetadataTags(item: PhotoResultItem): List<String> {
        val tags = ArrayList<String>(4)
        val bucket = item.bucketName.lowercase(Locale.ROOT)
        val name = item.displayName.lowercase(Locale.ROOT)
        if (bucket.contains("screenshot") || name.contains("screenshot")) {
            tags.add("screenshot")
            tags.add("screen")
        }
        if (bucket.contains("selfie") || name.contains("selfie")) {
            tags.add("selfie")
            tags.add("portrait")
        }
        return tags
    }

    private fun deriveOcrTags(ocr: String): List<String> {
        if (ocr.length < 16) return emptyList()
        val tags = ArrayList<String>(5)
        tags.add("text")
        tags.add("document")
        val lower = ocr.lowercase(Locale.ROOT)
        if (lower.contains("$") || lower.contains("€") || lower.contains("£") ||
            lower.contains("total") || lower.contains("subtotal") ||
            lower.contains("tax") || lower.contains("invoice") || lower.contains("receipt")
        ) {
            tags.add("receipt")
        }
        if (ocr.contains("{") && ocr.contains("}") &&
            (lower.contains("fun ") || lower.contains("const ") || lower.contains("import ") || lower.contains("def "))
        ) {
            tags.add("code")
        }
        return tags
    }

    private fun normalize(v: FloatArray) {
        var sum = 0f
        for (x in v) sum += x * x
        val norm = sqrt(sum)
        if (norm > 1e-6f) {
            for (i in v.indices) v[i] /= norm
        }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val len = minOf(a.size, b.size)
        var dot = 0f
        for (i in 0 until len) dot += a[i] * b[i]
        return dot
    }
}
