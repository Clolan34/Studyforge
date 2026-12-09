package com.readforge.app.documents

import com.readforge.app.DocumentImportException
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfficeExtractionTest {
    @get:Rule val work = TemporaryFolder()

    @Test fun wordReadsHeadingSectionsAndSkipsDeletedAndFieldText() {
        val document = """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:body>
           <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Lecture 1 &amp; notes</w:t></w:r></w:p>
           <w:p><w:r><w:t>Valid</w:t><w:tab/><w:t>text</w:t><w:br/><w:t>Second line</w:t></w:r>
              <w:del><w:r><w:t>Deleted text</w:t></w:r></w:del>
              <w:r><w:instrText>FIELD metadata</w:instrText></w:r></w:p>
           <w:p><w:pPr><w:pStyle w:val="Heading2"/></w:pPr><w:r><w:t>Next chapter</w:t></w:r></w:p>
           <w:p><w:r><w:t>Practice examples</w:t></w:r></w:p>
          </w:body>
         </w:document>""".trimIndent()
        val progress = ArrayList<Pair<Int, Int>>()
        val pages = OfficeText.read(zip("word/document.xml" to document), "docx") { a, b -> progress.add(a to b) }
        assertEquals(listOf("Lecture 1 & notes", "Next chapter"), pages.map { it.title })
        assertTrue(pages[0].text.contains("Valid\ttext\nSecond line"))
        assertFalse(pages[0].text.contains("Deleted"))
        assertFalse(pages[0].text.contains("FIELD"))
        assertEquals(listOf(0 to 1, 1 to 1), progress)
    }

    @Test fun presentationUsesRelationshipOrderAndKeepsEmptyPhysicalSlide() {
        val pages = OfficeText.read(presentation(), "pptx") { _, _ -> }
        assertEquals(listOf("Slide 1", "Slide 2", "Slide 3"), pages.map { it.label })
        assertEquals(listOf("Second slide", "", "First slide"), pages.map { it.text })
    }

    @Test fun presentationWillNotFollowAnExternalRelationship() {
        val f = presentation(second = """Target="https://example.invalid/missing.xml" TargetMode="External"""".trimIndent())
        assertThrows(DocumentImportException::class.java) { OfficeText.read(f, "pptx") { _, _ -> } }
    }

    @Test fun wordRejectsPackagedDocumentTypeDeclaration() {
        val document = """<!DOCTYPE document><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
            <w:body><w:p><w:r><w:t>Should not render</w:t></w:r></w:p></w:body></w:document>"""
        assertThrows(DocumentImportException::class.java) {
            OfficeText.read(zip("word/document.xml" to document), "docx") { _, _ -> }
        }
    }

    private fun presentation(second: String = """Target="slides/slide2.xml""""): File {
        val xml = """<p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
           xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
           <p:sldIdLst><p:sldId id="258" r:id="rId2"/><p:sldId id="259" r:id="rId3"/>
           <p:sldId id="257" r:id="rId1"/></p:sldIdLst></p:presentation>"""
        val type = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide"
        val rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
           <Relationship Id="rId1" Type="$type" Target="/ppt/slides/slide1.xml"/>
           <Relationship Id="rId2" Type="$type" $second/>
           <Relationship Id="rId3" Type="$type" Target="slides/slide3.xml"/>
           </Relationships>"""
        fun slide(text: String) = """<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
           xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld>
           <p:spTree><p:sp><p:txBody><a:p><a:r><a:t>$text</a:t></a:r></a:p></p:txBody></p:sp></p:spTree>
           </p:cSld></p:sld>"""
        return zip(
            "ppt/presentation.xml" to xml,
            "ppt/_rels/presentation.xml.rels" to rels,
            "ppt/slides/slide1.xml" to slide("First slide"),
            "ppt/slides/slide2.xml" to slide("Second slide"),
            "ppt/slides/slide3.xml" to slide(""),
        )
    }

    private fun zip(vararg files: Pair<String, String>): File {
        val file = work.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            val packageEntries = listOf("[Content_Types].xml" to "<Types/>") + files
            for ((name, data) in packageEntries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return file
    }
}
