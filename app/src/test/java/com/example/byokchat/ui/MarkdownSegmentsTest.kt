package com.example.byokchat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownSegmentsTest {

    private val f = "```"

    @Test
    fun noCodeBlockGivesSingleText() {
        assertEquals(listOf(MdSegment.Text("xin chao\nban")), parseMarkdownSegments("xin chao\nban"))
    }

    @Test
    fun blankInputGivesNothing() {
        assertTrue(parseMarkdownSegments("").isEmpty())
        assertTrue(parseMarkdownSegments("  \n \n").isEmpty())
    }

    @Test
    fun oneClosedBlock() {
        val r = parseMarkdownSegments("$f" + "Python\nprint(1)\nprint(2)\n$f")
        assertEquals(listOf(MdSegment.Code("python", "print(1)\nprint(2)", true)), r)
    }

    @Test
    fun unclosedBlockRunsToTheEnd() {
        val r = parseMarkdownSegments("truoc\n$f" + "kotlin\nfun a() {\n    1\n")
        assertEquals(
            listOf(MdSegment.Text("truoc"), MdSegment.Code("kotlin", "fun a() {\n    1", false)),
            r,
        )
    }

    @Test
    fun twoBlocksWithTextBetween() {
        val src = "mot\n$f\na\n$f\ngiua\n$f" + "js\nb\n$f\ncuoi"
        assertEquals(
            listOf(
                MdSegment.Text("mot"),
                MdSegment.Code("", "a", true),
                MdSegment.Text("giua"),
                MdSegment.Code("js", "b", true),
                MdSegment.Text("cuoi"),
            ),
            parseMarkdownSegments(src),
        )
    }

    @Test
    fun longerClosingFenceStillCloses() {
        val r = parseMarkdownSegments("$f\nx\n$f`\ntiep")
        assertEquals(listOf(MdSegment.Code("", "x", true), MdSegment.Text("tiep")), r)
    }

    @Test
    fun shorterClosingFenceDoesNotClose() {
        val r = parseMarkdownSegments("$f`\nx\n$f\ny")
        assertEquals(listOf(MdSegment.Code("", "x\n$f\ny", false)), r)
    }

    @Test
    fun fenceInMiddleOfLineIsNotABlock() {
        val src = "dung dau $f trong cau\ntiep"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun emptyBlock() {
        assertEquals(listOf(MdSegment.Code("", "", true)), parseMarkdownSegments("$f\n$f"))
    }

    @Test
    fun crlfIsHandled() {
        val r = parseMarkdownSegments("a\r\n$f" + "sh\r\nls\r\n$f\r\nb")
        assertEquals(listOf(MdSegment.Text("a"), MdSegment.Code("sh", "ls", true), MdSegment.Text("b")), r)
    }

    @Test
    fun indentedFencesWork() {
        val r = parseMarkdownSegments("  $f" + "py\n  x = 1\n  $f")
        assertEquals(listOf(MdSegment.Code("py", "  x = 1", true)), r)
    }

    @Test
    fun languageIsFirstWordLowercase() {
        val r = parseMarkdownSegments("$f" + "  Kotlin   title=abc\nz\n$f")
        assertEquals("kotlin", (r[0] as MdSegment.Code).language)
    }

    @Test
    fun infoStringWithBacktickIsNotAFence() {
        val src = "$f" + "js `x`\nabc"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun indentedFenceIsStillDetected() {
        val r = parseMarkdownSegments("  $f" + "python\n  x = 1\n  $f")
        assertEquals(listOf(MdSegment.Code("python", "  x = 1", true)), r)
    }

    @Test
    fun longerFenceNeedsLongerClosingFence() {
        // Mở bằng 4 dấu huyền: dòng đóng 3 dấu chưa đóng được khối (nó là chữ trong khối).
        val four = "````"
        val r = parseMarkdownSegments(four + "\nabc\n$f\nxyz\n" + four)
        assertEquals(listOf(MdSegment.Code("", "abc\n$f\nxyz", true)), r)
    }

    @Test
    fun unclosedBlockWithoutTrailingNewlineKeepsEveryLine() {
        val r = parseMarkdownSegments("$f" + "js\nvar a\nvar b")
        assertEquals(listOf(MdSegment.Code("js", "var a\nvar b", false)), r)
    }

    @Test
    fun textWithoutBackticksIsUnchanged() {
        val src = "dong 1\n\ndong 3 co ** dam **"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun bareImageUrlBecomesImageSegmentAfterText() {
        val url = "https://images.dog.ceo/breeds/pekinese/n02086079_6620.jpg"
        val src = "Kết quả ảnh cún:\n○ $url"
        assertEquals(
            listOf(MdSegment.Text(src), MdSegment.Image(url)),
            parseMarkdownSegments(src),
        )
    }

    @Test
    fun markdownImageSyntaxBecomesImageSegment() {
        val r = parseMarkdownSegments("Xem này: ![cún](https://x.com/dog.png) nhé")
        assertEquals(
            listOf(
                MdSegment.Text("Xem này: "),
                MdSegment.Image("https://x.com/dog.png"),
                MdSegment.Text(" nhé"),
            ),
            r,
        )
    }

    @Test
    fun imageUrlInCodeBlockStaysCode() {
        val r = parseMarkdownSegments("$f\nhttps://x.com/a.jpg\n$f")
        assertEquals(listOf(MdSegment.Code("", "https://x.com/a.jpg", true)), r)
    }

    @Test
    fun imageUrlInInlineCodeStaysText() {
        val src = "dùng `https://x.com/a.jpg` nhé"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun normalLinkToImageStaysText() {
        val src = "xem [ảnh này](https://x.com/a.jpg) nhé"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun nonImageBareUrlStaysText() {
        val src = "xem https://dog.ceo/api/breeds/image/random nhé"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun imageUrlWithQueryParams() {
        val url = "https://x.com/a.png?size=large"
        assertEquals(
            listOf(MdSegment.Text("ảnh: $url"), MdSegment.Image(url)),
            parseMarkdownSegments("ảnh: $url"),
        )
    }

    // ---------- HTML + bảng (08/12/2026) ----------

    @Test
    fun htmlFenceBecomesHtmlSegment() {
        val r = parseMarkdownSegments("$f" + "html\n<div>hi</div>\n$f")
        assertEquals(listOf(MdSegment.Html("<div>hi</div>", true)), r)
    }

    @Test
    fun unclosedHtmlFenceIsHtmlNotClosed() {
        val r = parseMarkdownSegments("truoc\n$f" + "html\n<div>hi")
        assertEquals(listOf(MdSegment.Text("truoc"), MdSegment.Html("<div>hi", false)), r)
    }

    @Test
    fun nonHtmlFenceStaysCode() {
        val r = parseMarkdownSegments("$f" + "js\nvar a = 1\n$f")
        assertEquals(listOf(MdSegment.Code("js", "var a = 1", true)), r)
    }

    @Test
    fun tableBecomesTableSegment() {
        val src = "Here is the data:\n| Name | Age |\n|---|---|\n| An | 25 |\n| Binh | 30 |\nDone."
        assertEquals(
            listOf(
                MdSegment.Text("Here is the data:"),
                MdSegment.Table("| Name | Age |\n|---|---|\n| An | 25 |\n| Binh | 30 |"),
                MdSegment.Text("Done."),
            ),
            parseMarkdownSegments(src),
        )
    }

    @Test
    fun pipeLineWithoutSeparatorStaysText() {
        val src = "a | b\nc | d"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun tableWithAlignmentStaysTable() {
        val src = "| A | B |\n| :--- | ---: |\n| 1 | 2 |"
        assertEquals(listOf(MdSegment.Table(src)), parseMarkdownSegments(src))
    }

    @Test
    fun tableInsideCodeBlockStaysCode() {
        val src = "$f\n| A |\n|---|\n| 1 |\n$f"
        assertEquals(listOf(MdSegment.Code("", "| A |\n|---|\n| 1 |", true)), parseMarkdownSegments(src))
    }

    @Test
    fun capTableRowsKeepsSmallTablesWhole() {
        val md = "| A |\n|---|\n| 1 |\n| 2 |"
        assertEquals(md to 2, capTableRows(md))
    }

    @Test
    fun capTableRowsTruncatesBigTables() {
        val rows = (1..60).joinToString("\n") { "| $it |" }
        val md = "| A |\n|---|\n$rows"
        val (capped, total) = capTableRows(md)
        assertEquals(60, total)
        assertEquals(52, capped.lines().size) // header + separator + 50 rows
        assertTrue(capped.endsWith("| 50 |"))
    }

    // ---------- HTML trần dạng khối (08/12/2026) ----------

    @Test
    fun bareDivBlockBecomesHtmlSegment() {
        val src = "truoc\n<div style=\"color: red;\">\n<p>hello</p>\n</div>\nsau"
        assertEquals(
            listOf(
                MdSegment.Text("truoc"),
                MdSegment.Html("<div style=\"color: red;\">\n<p>hello</p>\n</div>", true),
                MdSegment.Text("sau"),
            ),
            parseMarkdownSegments(src),
        )
    }

    @Test
    fun barePBlockBecomesHtmlSegment() {
        val src = "truoc\n<p>hello</p>\nsau"
        assertEquals(
            listOf(
                MdSegment.Text("truoc"),
                MdSegment.Html("<p>hello</p>", true),
                MdSegment.Text("sau"),
            ),
            parseMarkdownSegments(src),
        )
    }

    @Test
    fun fencedHtmlAndBareHtmlCoexist() {
        val src = "$f" + "html\n<div>a</div>\n$f\ngiua\n<div>b</div>"
        assertEquals(
            listOf(
                MdSegment.Html("<div>a</div>", true),
                MdSegment.Text("giua"),
                MdSegment.Html("<div>b</div>", true),
            ),
            parseMarkdownSegments(src),
        )
    }

    @Test
    fun singleLineDivBlockIsHtml() {
        val r = parseMarkdownSegments("truoc\n<div class=\"x\">hi</div>\nsau")
        assertEquals(
            listOf(
                MdSegment.Text("truoc"),
                MdSegment.Html("<div class=\"x\">hi</div>", true),
                MdSegment.Text("sau"),
            ),
            r,
        )
    }

    @Test
    fun unclosedBareDivIsHtmlNotClosed() {
        val src = "truoc\n<div style=\"color: red;\">\n<p>hello"
        assertEquals(
            listOf(
                MdSegment.Text("truoc"),
                MdSegment.Html("<div style=\"color: red;\">\n<p>hello", false),
            ),
            parseMarkdownSegments(src),
        )
    }

    @Test
    fun unclosedBareDivWithTrailingNewlineDropsEmptyLine() {
        val r = parseMarkdownSegments("truoc\n<div>\n<p>hello\n")
        assertEquals(
            listOf(MdSegment.Text("truoc"), MdSegment.Html("<div>\n<p>hello", false)),
            r,
        )
    }

    @Test
    fun nestedSameTagDivsAreOneBlock() {
        val src = "<div>\n<div>trong</div>\n</div>\nsau"
        assertEquals(
            listOf(
                MdSegment.Html("<div>\n<div>trong</div>\n</div>", true),
                MdSegment.Text("sau"),
            ),
            parseMarkdownSegments(src),
        )
    }

    @Test
    fun inlineHtmlInSentenceStaysText() {
        val src = "dung the <b>dam</b> va <span>nhan</span> trong cau\nxem <br> nua"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun inlineTagAtLineStartStaysText() {
        val src = "<span>hello</span>\n<br>\ntext"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun blockTagNotAtLineStartStaysText() {
        val src = "xem <div> nay\ntiep"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun divLikeTagNameDoesNotOpenBlock() {
        val src = "<divx>hello</divx>"
        assertEquals(listOf(MdSegment.Text(src)), parseMarkdownSegments(src))
    }

    @Test
    fun selfClosingDivIsSingleLineClosedBlock() {
        val r = parseMarkdownSegments("truoc\n<div/>\nsau")
        assertEquals(
            listOf(
                MdSegment.Text("truoc"),
                MdSegment.Html("<div/>", true),
                MdSegment.Text("sau"),
            ),
            r,
        )
    }

    @Test
    fun sectionTagAndUppercaseTagAreHtml() {
        val r = parseMarkdownSegments("<SECTION>\nx\n</SECTION>")
        assertEquals(listOf(MdSegment.Html("<SECTION>\nx\n</SECTION>", true)), r)
    }

    @Test
    fun bareHtmlTableBlockBecomesHtml() {
        val src = "<table>\n<tr><td>1</td></tr>\n</table>\nsau"
        assertEquals(
            listOf(
                MdSegment.Html("<table>\n<tr><td>1</td></tr>\n</table>", true),
                MdSegment.Text("sau"),
            ),
            parseMarkdownSegments(src),
        )
    }

    @Test
    fun markdownTableInsideDivStaysInHtmlBlock() {
        val src = "<div>\n| A | B |\n|---|---|\n| 1 | 2 |\n</div>"
        assertEquals(listOf(MdSegment.Html(src, true)), parseMarkdownSegments(src))
    }

    @Test
    fun realCaseBareDivWithParagraphsBecomesHtml() {
        val src = "Và cuối cùng, để thử thách khả năng render HTML của app, em thả thẳng một đoạn HTML thuần vào đây xem sao nhé:\n\n<div style=\"border: 1px dashed #ff4757; padding: 12px; margin: 10px 0; border-radius: 6px; background-color: #fff5f5;\">\n    <p style=\"color: #ff4757; font-weight: bold; margin: 0;\">🔥 Khối HTML thuần túy:</p>\n    <p style=\"margin: 5px 0 0 0; color: #333;\">Đoạn này được bọc trong thẻ <code>&lt;div&gt;</code> kèm inline CSS.</p>\n</div>\n\nAnh cứ copy nguyên đống này vào app test đi nhé!"
        val r = parseMarkdownSegments(src)
        assertEquals(3, r.size)
        assertTrue(r[0] is MdSegment.Text)
        assertEquals(
            MdSegment.Html(
                "<div style=\"border: 1px dashed #ff4757; padding: 12px; margin: 10px 0; border-radius: 6px; background-color: #fff5f5;\">\n    <p style=\"color: #ff4757; font-weight: bold; margin: 0;\">🔥 Khối HTML thuần túy:</p>\n    <p style=\"margin: 5px 0 0 0; color: #333;\">Đoạn này được bọc trong thẻ <code>&lt;div&gt;</code> kèm inline CSS.</p>\n</div>",
                true,
            ),
            r[1],
        )
        assertTrue(r[2] is MdSegment.Text)
    }
}
