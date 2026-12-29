package com.folderspan.service.network

import kotlin.time.Instant

internal class RestrictedS3Page(val exists: Boolean, val entries: List<RestrictedNetworkEntry>)

// Accept the flat ListObjectsV2 fields without normalizing keys, decoding them twice or following a cursor.
internal fun parseRestrictedPage(data: ByteArray, bucket: String, prefix: String, probe: Boolean): RestrictedS3Page {
    val text = data.decodeToString(throwOnInvalidSequence = true).trim()
    val xml = if (text.startsWith("<?xml ")) text.substringAfter("?>", "").trimStart() else text
    val open = xml.substringBefore('>')
    if (open != "<ListBucketResult" && open != "<ListBucketResult xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\"") {
        restrictedFailure()
    }
    val close = "</ListBucketResult>"
    if (!xml.endsWith(close)) restrictedFailure()
    val metadata = mutableMapOf<String, String>()
    val entries = mutableListOf<RestrictedNetworkEntry>()
    val paths = mutableSetOf<String>()
    var count = 0
    var outputBytes = 0
    for ((tag, value) in xmlFields(xml.substring(open.length + 1, xml.length - close.length))) {
        if (tag != "Contents" && tag != "CommonPrefixes") {
            if ('<' in value || metadata.put(tag, value) != null) restrictedFailure()
            continue
        }
        if (++count > if (probe) 1 else MAX_S3_ITEMS + 1) restrictedFailure("resource_exhausted")
        val fields = mutableMapOf<String, String>()
        for ((name, item) in xmlFields(value)) {
            if (name in setOf("Key", "Size", "Prefix", "LastModified", "ETag") && fields.put(name, item) != null) restrictedFailure()
        }
        val folder = tag == "CommonPrefixes"
        val key = xmlValue(fields[if (folder) "Prefix" else "Key"] ?: restrictedFailure())
        if (!key.startsWith(prefix) || !paths.add(key.removeSuffix("/"))) restrictedFailure("permission_denied")
        val size = if (folder) 0L else fields["Size"]?.toLongOrNull()?.takeIf { it in 0..MAX_S3_SIZE } ?: restrictedFailure()
        if (key == prefix && !folder && size == 0L) continue // Directory marker, not a child.
        val suffix = key.removePrefix(prefix)
        val leaf = if (folder && suffix.endsWith('/')) suffix.dropLast(1) else suffix
        val path = "/$prefix$leaf"
        if (leaf.isEmpty() || '/' in leaf || folder != key.endsWith('/') || !safeS3Path(path)) {
            restrictedFailure("permission_denied")
        }
        val version = fields["ETag"]?.let { restrictedVersion(xmlValue(it)) }.orEmpty()
        val modified = fields["LastModified"]?.let { Instant.parse(it).toEpochMilliseconds() } ?: 0L
        outputBytes += path.encodeToByteArray().size + leaf.encodeToByteArray().size + version.length + 96
        if (outputBytes > MAX_S3_LIST_BYTES || entries.size == MAX_S3_ITEMS) restrictedFailure("resource_exhausted")
        entries += RestrictedNetworkEntry(path, folder, size, modified, version)
    }
    if (metadata["Prefix"]?.let(::xmlValue) != prefix ||
        metadata["Name"]?.let { xmlValue(it) != bucket } == true ||
        metadata["Delimiter"]?.let { it != "/" } == true || "EncodingType" in metadata ||
        metadata["KeyCount"]?.let { it.toIntOrNull() != count } == true
    ) restrictedFailure()
    val truncated = metadata["IsTruncated"]?.toBooleanStrictOrNull() ?: restrictedFailure()
    if (truncated && !probe) restrictedFailure("resource_exhausted")
    if (truncated && count == 0 || !truncated && "NextContinuationToken" in metadata) restrictedFailure()
    return RestrictedS3Page(count > 0, entries)
}

private fun xmlFields(body: String): Sequence<Pair<String, String>> = sequence {
    var index = 0
    while (index < body.length) {
        if (body[index].isWhitespace()) {
            index++
            continue
        }
        if (body[index] != '<') restrictedFailure()
        val end = body.indexOf('>', index + 1)
        if (end !in index + 2..index + 65) restrictedFailure()
        val tag = body.substring(index + 1, end)
        if (tag.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' }) restrictedFailure()
        val closing = "</$tag>"
        val finish = body.indexOf(closing, end + 1)
        if (finish < 0) restrictedFailure()
        yield(tag to body.substring(end + 1, finish))
        index = finish + closing.length
    }
}

private fun xmlValue(raw: String): String = buildString {
    var index = 0
    while (index < raw.length) {
        val c = raw[index++]
        when (c) {
            '<' -> restrictedFailure()
            '&' -> {
                val end = raw.indexOf(';', index)
                if (end !in index + 1..index + 4) restrictedFailure()
                append(when (raw.substring(index, end)) {
                    "lt" -> '<'
                    "gt" -> '>'
                    "quot" -> '"'
                    "apos" -> '\''
                    "amp" -> '&'
                    else -> restrictedFailure()
                })
                index = end + 1
            }
            else -> append(c)
        }
    }
}
