package com.example.byokchat.tools

import com.example.byokchat.browser.CellGrid


internal suspend fun WebTools.executeScreenshot(
    session: BrowserSessionGateway,
    saveImage: suspend (ByteArray) -> String?,
    attach: suspend (String) -> Boolean,
): String {
    val capture = try {
        session.screenshot()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return webError("Could not take a screenshot: ${e.message ?: e.javaClass.simpleName}")
    }
    if (capture.bytes.isEmpty()) {
        return webError("Could not take a screenshot: the page view returned an empty image.")
    }
    val path = saveImage(capture.bytes)
        ?: return webError("Could not take a screenshot: the captured image could not be saved.")
    if (!attach(path)) {
        return webError("Could not take a screenshot: the image could not be attached to the tool result.")
    }
    return buildString {
        append("Screenshot attached. " + UntrustedContent.IMAGE_RULE + " ")
        append("Columns A-O across the top, ")
        append("rows 1-27 down the left; name a cell by column and row, ")
        append("for example C10.\n")
        append("Use the screenshot to understand the page context unless a visual target ")
        append("must be clicked, tapped, dragged, or otherwise located on the grid. ")
        append("When a target location is required:\n")
        append("Step 1: locate the target object's centre point.\n")
        append("Step 2: select the grid cell containing that point.\n")
        append("Step 3: before calling the tool, check once more that the object's ")
        append("centre really belongs to the selected cell.\n")
        append("Example: {\"cell\":\"E11\"}. ")
        append("Zoom takes one cell or an area like A1:F5. Zoom only when the target is very small.")
        append(maskingNote(capture.maskedFieldCount, capture.uninspectableFrameCount))
    }
}

internal suspend fun WebTools.executeScreenshotFullPage(
    session: BrowserSessionGateway,
    saveImage: suspend (ByteArray) -> String?,
    attach: suspend (String) -> Boolean,
): String {
    val capture = try {
        session.screenshotFullPage()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return webError(
            "Could not take a full-page screenshot: " +
                (e.message ?: e.javaClass.simpleName),
        )
    }
    if (capture.images.isEmpty() || capture.tiles.isEmpty()) {
        return webError(
            "Could not take a full-page screenshot: the page view returned no tiles.",
        )
    }
    var attached = 0
    for ((index, bytes) in capture.images.withIndex()) {
        val path = saveImage(bytes) ?: return webError(
            "Full-page image ${index + 1} of ${capture.images.size} could not be saved; " +
                "$attached image(s) were attached before it.",
        )
        if (!attach(path)) {
            return webError(
                "Full-page image ${index + 1} of ${capture.images.size} could not be " +
                    "attached to the tool result; $attached image(s) were attached before it.",
            )
        }
        attached++
    }
    return buildString {
        append(
            "Full-page overview attached: ${capture.images.size} image(s), " +
                UntrustedContent.IMAGE_RULE + " " +
                "${capture.tiles.size} numbered tile(s), page height " +
                "${capture.pageHeightCss} CSS px, captured to y=${capture.capturedToYCss}. ",
        )
        append(
            "Tiles read left to right, then down to the next row. " +
                "Tile positions cannot be clicked; to act in a tile, scroll with " +
                "web_scroll target_y set to that tile's y, then call web_screenshot.\n",
        )
        append("Tiles: ")
        append(
            capture.tiles.joinToString(", ") { (number, yStart, yEnd) ->
                "#$number y$yStart-$yEnd"
            },
        )
        append(".\n")
        if (capture.limitReached) {
            append(
                "Capture stopped at the length limit: the page continues past " +
                    "y=${capture.capturedToYCss} and was not captured beyond it.\n",
            )
        }
        if (capture.finalYCss == capture.originalYCss) {
            append("Scroll position restored to y=${capture.finalYCss}.")
        } else {
            append(
                "Scroll position is now y=${capture.finalYCss} " +
                    "(it was y=${capture.originalYCss} before capture).",
            )
        }
        append(maskingNote(capture.maskedFieldCount, capture.uninspectableFrameCount))
    }
}

internal suspend fun WebTools.executeZoom(
    session: BrowserSessionGateway,
    cell: String,
    saveImage: suspend (ByteArray) -> String?,
    attach: suspend (String) -> Boolean,
): String {
    val region = CellGrid.parseZoom(cell.trim())
        ?: return webError("Cell \"$cell\" is outside the grid (columns A-O, rows 1-27). Zoom one cell like A4 or an area like A1:F5.")
    val capture = try { session.zoomRegion(region.col0, region.row0, region.col1, region.row1) }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: Exception) { return webError("Could not zoom cell ${cell.uppercase()}: ${e.message ?: e.javaClass.simpleName}") }
    if (capture.bytes.isEmpty()) return webError("Could not zoom cell ${cell.uppercase()}: the page view returned an empty image.")
    val path = saveImage(capture.bytes) ?: return webError("Could not zoom cell ${cell.uppercase()}: the image could not be saved.")
    if (!attach(path)) return webError("Could not zoom cell ${cell.uppercase()}: the image could not be attached to the tool result.")
    val colRange = if (region.cols == 1) {
        "${region.colLabels.single()}"
    } else {
        "${region.colLabels.first()}-${region.colLabels.last()}"
    }
    val rowRange = if (region.rows == 1) {
        "${region.rowLabels.single()}"
    } else {
        "${region.rowLabels.first()}-${region.rowLabels.last()}"
    }
    return "Zoomed ${region.label} attached, enlarged. " +
        UntrustedContent.IMAGE_RULE + " Columns $colRange " +
        "across the top, rows $rowRange down the left — the same main " +
        "grid labels as the screenshot, no sub-grid.\n" +
        "Step 1: locate the target object's centre point.\n" +
        "Step 2: select the grid cell containing that point.\n" +
        "Step 3: before calling the tool, check once more that the object's " +
        "centre really belongs to the selected cell.\n" +
        "Example: {\"cell\":\"${region.centreName}\"}. " +
        maskingNote(capture.maskedFieldCount, capture.uninspectableFrameCount).trim()
}
