package com.example.byokchat.youtube

import com.example.byokchat.tools.Risk
import com.example.byokchat.tools.ToolGroup
import com.example.byokchat.tools.ToolMode
import com.example.byokchat.tools.YouTubeTools
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeToolsTest {

    @Test
    fun threeToolsWithLockedUidsNamesAndDefaults() {
        val tools = YouTubeTools.build()
        assertEquals(listOf("youtube_search", "youtube_comments", "youtube_download"), tools.map { it.uid })
        assertEquals(listOf("youtube_search", "youtube_comments", "youtube_download"), tools.map { it.defaultName })
        assertEquals(ToolGroup.MEDIA, tools[0].group)
        assertEquals(ToolGroup.MEDIA, tools[1].group)
        assertEquals(ToolGroup.MEDIA, tools[2].group)
        assertEquals(Risk.READ, tools[0].risk)
        assertEquals(Risk.READ, tools[1].risk)
        assertEquals(Risk.WRITE, tools[2].risk)
        assertEquals(ToolMode.AUTO, tools[0].defaultMode)
        assertEquals(ToolMode.ASK, tools[2].defaultMode)
        assertFalse(tools[0].needsWorkspace)
        assertTrue(tools[2].needsWorkspace)
    }

    @Test
    fun searchAndCommentsSchemasHaveLockedDefaultsInDescriptions() {
        val tools = YouTubeTools.build()
        val search = tools[0]
        assertTrue(search.defaultDescription.contains("default 20"))
        val searchProps = search.schema["properties"] as JsonObject
        assertTrue(((searchProps["q"] as JsonObject)["description"] as JsonPrimitive).content.contains("Not needed when channel_id is given"))
        assertTrue(((searchProps["channel_id"] as JsonObject)["description"] as JsonPrimitive).content.contains("Only search videos in this channel"))
        assertFalse(search.schema["required"]?.let { (it as JsonArray).map { e -> (e as JsonPrimitive).content } }?.contains("q") == true)
        assertTrue(search.defaultDescription.contains("from a YouTube link"))
        val comments = tools[1]
        assertTrue(comments.defaultDescription.contains("Default 20 threads"))
        val download = tools[2]
        assertTrue(download.defaultDescription.contains("lists the available subtitle tracks and picks one by itself"))
        assertTrue(download.defaultDescription.contains("plain text (txt) by default"))
        val kind = (download.schema["properties"] as JsonObject)["kind"] as JsonObject
        val kinds = (kind["enum"] as JsonArray).map { (it as JsonPrimitive).content }
        assertEquals(listOf("audio", "video", "transcript"), kinds)
        val format = (download.schema["properties"] as JsonObject)["format"] as JsonObject
        val formats = (format["enum"] as JsonArray).map { (it as JsonPrimitive).content }
        assertEquals(listOf("txt", "srt"), formats)
    }
}
