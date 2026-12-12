package com.woodearth.downloader.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 任务持久化。用 JSON 单文件，够用且好排查。
 * 只存恢复所需的最小信息：进度落在每个分片上，所以重启后能从断点续。
 */
class TaskStore(private val file: File) {

    fun load(): List<DownloadTask> = runCatching {
        if (!file.exists()) return emptyList()
        val root = JSONObject(file.readText())
        val arr = root.optJSONArray("tasks") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            runCatching { parseTask(arr.getJSONObject(i)) }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun save(tasks: List<DownloadTask>) {
        runCatching {
            val arr = JSONArray()
            tasks.forEach { arr.put(writeTask(it)) }
            val root = JSONObject().put("tasks", arr)
            file.parentFile?.mkdirs()
            // 先写临时文件再原子替换，避免写到一半被杀造成文件损坏
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    private fun writeTask(t: DownloadTask): JSONObject {
        val segs = JSONArray()
        t.segments.forEach { s ->
            segs.put(
                JSONObject()
                    .put("i", s.index)
                    .put("s", s.start)
                    .put("e", s.end)
                    .put("d", s.downloaded)
            )
        }
        return JSONObject()
            .put("id", t.id)
            .put("url", t.url)
            .put("name", t.fileName)
            .put("total", t.totalBytes)
            .put("status", t.status.name)
            .put("range", t.supportsRange)
            .put("created", t.createdAt)
            .put("activeMs", t.activeMillis)
            .put("uri", t.publicUri ?: "")
            .put("headers", JSONObject(t.requestHeaders as Map<*, *>))
            .put("metered", t.meteredAllowed)
            .put("segments", segs)
            .put("opt", writeOptions(t.options))
    }

    private fun writeOptions(o: TaskOptions): JSONObject = JSONObject().apply {
        put("name", o.fileName)
        o.segments?.let { put("seg", it) }
        o.connections?.let { put("conn", it) }
        put("proxyMode", o.proxyMode.name)
        put("proxySpec", o.proxySpec)
        put("cookie", o.cookie)
        put("referer", o.referer)
        put("headers", JSONObject(o.extraHeaders as Map<*, *>))
        put("tree", o.saveTreeUri ?: "")
    }

    private fun parseOptions(o: JSONObject?): TaskOptions {
        if (o == null) return TaskOptions()
        return TaskOptions(
            fileName = o.optString("name"),
            segments = o.optInt("seg", 0).takeIf { it > 0 },
            connections = o.optInt("conn", 0).takeIf { it > 0 },
            proxyMode = runCatching {
                ProxyMode.valueOf(o.optString("proxyMode", ProxyMode.DIRECT.name))
            }.getOrDefault(ProxyMode.DIRECT),
            proxySpec = o.optString("proxySpec"),
            cookie = o.optString("cookie"),
            referer = o.optString("referer"),
            extraHeaders = o.optJSONObject("headers")?.let { h ->
                h.keys().asSequence().associateWith { k -> h.optString(k) }
            } ?: emptyMap(),
            saveTreeUri = o.optString("tree").takeIf { it.isNotBlank() },
        )
    }

    private fun parseTask(o: JSONObject): DownloadTask {
        val segsArr = o.getJSONArray("segments")
        val segs = (0 until segsArr.length()).map { i ->
            val s = segsArr.getJSONObject(i)
            Segment(
                index = s.getInt("i"),
                start = s.getLong("s"),
                end = s.getLong("e"),
                downloaded = s.optLong("d"),
            )
        }
        val status = runCatching { TaskStatus.valueOf(o.getString("status")) }
            .getOrDefault(TaskStatus.Paused)
        return DownloadTask(
            id = o.getString("id"),
            url = o.getString("url"),
            fileName = o.getString("name"),
            totalBytes = o.getLong("total"),
            // 恢复出来的任务一律置为暂停：等用户点继续，避免启动即抢带宽
            status = if (status == TaskStatus.Done) TaskStatus.Done else TaskStatus.Paused,
            segments = segs,
            supportsRange = o.optBoolean("range", true),
            createdAt = o.optLong("created"),
            publicUri = o.optString("uri").takeIf { it.isNotBlank() },
            meteredAllowed = o.optBoolean("metered", false),
            requestHeaders = o.optJSONObject("headers")?.let { h ->
                h.keys().asSequence().associateWith { k -> h.optString(k) }
            } ?: emptyMap(),
            options = parseOptions(o.optJSONObject("opt")),
            activeMillis = o.optLong("activeMs"),
        )
    }
}
