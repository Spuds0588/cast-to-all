package dev.casttoall.app.slides

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PptxParserTest {

    private val ns = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
        "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
        "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""

    @Test
    fun parsesDeckTextPicturesTablesAndGroups() {
        val deck = PptxParser.parse(buildDeck())
        assertEquals(12192000.0, deck.widthEmu, 0.0)
        assertEquals(6858000.0, deck.heightEmu, 0.0)
        assertEquals(3, deck.slides.size)

        val slide1 = deck.slides[0]
        assertEquals(0xFFF4F4F4.toInt(), slide1.background)
        // Layout decoration comes before slide shapes.
        val deco = slide1.elements.first() as PptxElement.Shape
        assertEquals(0xFF4472C4.toInt(), deco.fill)
        assertEquals(PptxBox(0.0, 0.0, 300000.0, 100000.0), deco.box)

        val title = slide1.elements.filterIsInstance<PptxElement.Shape>()
            .first { it.text?.paragraphs?.firstOrNull()?.runs?.firstOrNull()?.text == "Hello Slides" }
        // Placeholder geometry comes from the slide layout.
        assertEquals(PptxBox(609600.0, 274320.0, 10972800.0, 1143000.0), title.box)
        val titleRun = title.text!!.paragraphs[0].runs[0]
        assertEquals(40.0, titleRun.sizePt, 0.0)
        assertTrue(titleRun.bold)

        val body = slide1.elements.filterIsInstance<PptxElement.Shape>()
            .first { it.text?.paragraphs?.firstOrNull()?.runs?.firstOrNull()?.text == "First" }
        assertEquals(PptxBox(609600.0, 1600200.0, 10972800.0, 3657600.0), body.box)
        val paragraphs = body.text!!.paragraphs
        assertEquals(2, paragraphs.size)
        assertEquals("• ", paragraphs[0].bullet)
        assertEquals("• ", paragraphs[1].bullet)
        val first = paragraphs[0].runs[0]
        assertEquals(28.0, first.sizePt, 0.0)
        assertTrue(first.bold)
        assertEquals(0xFFFF0000.toInt(), first.color)
        val second = paragraphs[1].runs[0]
        assertEquals(20.0, second.sizePt, 0.0)
        assertFalse(second.bold)
        assertEquals(0xFF000000.toInt(), second.color)

        val picture = slide1.elements.filterIsInstance<PptxElement.Picture>().single()
        assertEquals(PptxBox(1000000.0, 2000000.0, 3000000.0, 2000000.0), picture.box)
        assertTrue(picture.data.isNotEmpty())
        assertEquals(0.1f, picture.crop.left, 0.0001f)
        assertEquals(0.2f, picture.crop.bottom, 0.0001f)

        val slide2 = deck.slides[1]
        assertEquals(0xFF112233.toInt(), slide2.background)
        val table = slide2.elements.filterIsInstance<PptxElement.Table>().single()
        assertEquals(listOf(1000000.0, 2000000.0), table.columnsEmu)
        assertEquals(1, table.rows.size)
        assertEquals(2, table.rows[0].cells.size)
        val cellText = table.rows[0].cells[0].text!!.paragraphs[0].runs[0].text
        assertEquals("A", cellText)
        assertEquals(0xFFFFFFFF.toInt(), table.rows[0].cells[0].fill)
        assertFalse(table.rows[0].cells[0].merged)

        val slide3 = deck.slides[2]
        val grouped = slide3.elements.filterIsInstance<PptxElement.Shape>()
            .first { it.fill == 0xFF00FF00.toInt() }
        assertEquals(PptxBox(2000000.0, 1000000.0, 2000000.0, 1000000.0), grouped.box)

        assertNotNull(slide1)
        assertNull(slide1.elements.filterIsInstance<PptxElement.Table>().firstOrNull())
    }

    @Test
    fun appliesLayoutPlaceholderStylesAndTint() {
        val deck = PptxParser.parse(buildLayoutStyleDeck())
        val shape = deck.slides[0].elements.filterIsInstance<PptxElement.Shape>()
            .first { it.text?.paragraphs?.firstOrNull()?.runs?.firstOrNull()?.text == "Subtitle text" }
        val paragraph = shape.text!!.paragraphs[0]
        assertEquals(PptxAlign.CENTER, paragraph.align)
        assertNull(paragraph.bullet)
        val run = paragraph.runs[0]
        assertEquals(32.0, run.sizePt, 0.0)
        assertEquals(0xFF404040.toInt(), run.color)
    }

    @Test
    fun rejectsEmptyAndNonPowerPointFiles() {
        try {
            PptxParser.parse(ByteArray(0))
            fail("empty input should fail")
        } catch (expected: PptxException) {
            // expected
        }
        try {
            PptxParser.parse("not a zip".toByteArray())
            fail("non-zip input should fail")
        } catch (expected: PptxException) {
            // expected
        }
        val zip = zipOf(mapOf("word/document.xml" to "<doc/>".toByteArray()))
        try {
            PptxParser.parse(zip)
            fail("zip without presentation should fail")
        } catch (expected: PptxException) {
            // expected
        }
    }

    private fun zipOf(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun buildLayoutStyleDeck(): ByteArray {
        val files = LinkedHashMap<String, ByteArray>()
        files["ppt/presentation.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:presentation $ns>
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent().toByteArray()
        files["ppt/_rels/presentation.xml.rels"] = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent().toByteArray()
        files["ppt/slideMasters/slideMaster1.xml"] = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldMaster $ns>
              <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
              <p:txStyles>
                <p:titleStyle><a:lvl1pPr><a:defRPr sz="4400"/></a:lvl1pPr></p:titleStyle>
                <p:bodyStyle><a:lvl1pPr><a:buChar char="•"/><a:defRPr sz="3200"><a:solidFill><a:schemeClr val="tx1"/></a:solidFill></a:defRPr></a:lvl1pPr></p:bodyStyle>
                <p:otherStyle><a:lvl1pPr><a:defRPr sz="1800"/></a:lvl1pPr></p:otherStyle>
              </p:txStyles>
            </p:sldMaster>
        """.trimIndent().toByteArray()
        files["ppt/slideLayouts/slideLayout1.xml"] = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldLayout $ns>
              <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="2" name="Subtitle"/><p:cNvSpPr/><p:nvPr><p:ph type="subTitle" idx="1"/></p:nvPr></p:nvSpPr>
                  <p:spPr><a:xfrm><a:off x="1371600" y="3886200"/><a:ext cx="6400800" cy="1752600"/></a:xfrm></p:spPr>
                  <p:txBody><a:bodyPr/><a:lstStyle>
                    <a:lvl1pPr algn="ctr"><a:buNone/><a:defRPr><a:solidFill><a:schemeClr val="tx1"><a:tint val="75000"/></a:schemeClr></a:solidFill></a:defRPr></a:lvl1pPr>
                  </a:lstStyle></p:txBody>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sldLayout>
        """.trimIndent().toByteArray()
        files["ppt/slides/slide1.xml"] = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld $ns>
              <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="2" name="Subtitle"/><p:cNvSpPr/><p:nvPr><p:ph type="subTitle" idx="1"/></p:nvPr></p:nvSpPr>
                  <p:spPr/>
                  <p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang="en-US"/><a:t>Subtitle text</a:t></a:r></a:p></p:txBody>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent().toByteArray()
        files["ppt/slides/_rels/slide1.xml.rels"] = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
            </Relationships>
        """.trimIndent().toByteArray()
        return zipOf(files)
    }

    private fun buildDeck(): ByteArray {
        val png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Y9ZQmcAAAAASUVORK5CYII=",
        )
        val files = LinkedHashMap<String, ByteArray>()
        files["ppt/presentation.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:presentation $ns>
              <p:sldIdLst>
                <p:sldId id="256" r:id="rId2"/>
                <p:sldId id="257" r:id="rId3"/>
                <p:sldId id="258" r:id="rId4"/>
              </p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent().toByteArray()
        files["ppt/_rels/presentation.xml.rels"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
              <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide2.xml"/>
              <Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide3.xml"/>
            </Relationships>
        """.trimIndent().toByteArray()
        files["ppt/theme/theme1.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Test">
              <a:themeElements>
                <a:clrScheme name="Test">
                  <a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1>
                  <a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1>
                  <a:dk2><a:srgbClr val="1F497D"/></a:dk2>
                  <a:lt2><a:srgbClr val="EEECE1"/></a:lt2>
                  <a:accent1><a:srgbClr val="4472C4"/></a:accent1>
                  <a:accent2><a:srgbClr val="ED7D31"/></a:accent2>
                  <a:accent3><a:srgbClr val="A5A5A5"/></a:accent3>
                  <a:accent4><a:srgbClr val="FFC000"/></a:accent4>
                  <a:accent5><a:srgbClr val="5B9BD5"/></a:accent5>
                  <a:accent6><a:srgbClr val="70AD47"/></a:accent6>
                  <a:hlink><a:srgbClr val="0563C1"/></a:hlink>
                  <a:folHlink><a:srgbClr val="954F72"/></a:folHlink>
                </a:clrScheme>
              </a:themeElements>
            </a:theme>
        """.trimIndent().toByteArray()
        files["ppt/slideMasters/slideMaster1.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sldMaster $ns>
              <p:cSld>
                <p:bg><p:bgPr><a:solidFill><a:srgbClr val="F4F4F4"/></a:solidFill></p:bgPr></p:bg>
                <p:spTree>
                  <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                  <p:grpSpPr/>
                </p:spTree>
              </p:cSld>
              <p:txStyles>
                <p:titleStyle>
                  <a:lvl1pPr algn="l"><a:defRPr sz="4000" b="1"/></a:lvl1pPr>
                </p:titleStyle>
                <p:bodyStyle>
                  <a:lvl1pPr algn="l"><a:defRPr sz="2000"/><a:buChar char="•"/></a:lvl1pPr>
                  <a:lvl2pPr algn="l"><a:defRPr sz="1600"/><a:buChar char="–"/></a:lvl2pPr>
                </p:bodyStyle>
                <p:otherStyle>
                  <a:lvl1pPr algn="l"><a:defRPr sz="1800"/></a:lvl1pPr>
                </p:otherStyle>
              </p:txStyles>
            </p:sldMaster>
        """.trimIndent().toByteArray()
        files["ppt/slideLayouts/slideLayout1.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sldLayout $ns>
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                  <p:grpSpPr/>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="2" name="Decoration"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="0" y="0"/><a:ext cx="300000" cy="100000"/></a:xfrm>
                      <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                      <a:solidFill><a:schemeClr val="accent1"/></a:solidFill>
                    </p:spPr>
                  </p:sp>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="3" name="Title"/><p:cNvSpPr/><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="609600" y="274320"/><a:ext cx="10972800" cy="1143000"/></a:xfrm>
                    </p:spPr>
                  </p:sp>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="4" name="Body"/><p:cNvSpPr/><p:nvPr><p:ph idx="1"/></p:nvPr></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="609600" y="1600200"/><a:ext cx="10972800" cy="3657600"/></a:xfrm>
                    </p:spPr>
                  </p:sp>
                </p:spTree>
              </p:cSld>
            </p:sldLayout>
        """.trimIndent().toByteArray()
        files["ppt/slides/slide1.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld $ns>
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                  <p:grpSpPr/>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="2" name="Title"/><p:cNvSpPr/><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                    <p:spPr/>
                    <p:txBody>
                      <a:bodyPr/>
                      <a:lstStyle/>
                      <a:p><a:r><a:rPr lang="en-US"/><a:t>Hello Slides</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="3" name="Body"/><p:cNvSpPr/><p:nvPr><p:ph idx="1"/></p:nvPr></p:nvSpPr>
                    <p:spPr/>
                    <p:txBody>
                      <a:bodyPr/>
                      <a:lstStyle/>
                      <a:p>
                        <a:r><a:rPr lang="en-US" sz="2800" b="1"><a:solidFill><a:srgbClr val="FF0000"/></a:solidFill></a:rPr><a:t>First</a:t></a:r>
                      </a:p>
                      <a:p><a:r><a:rPr lang="en-US"/><a:t>Second</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                  <p:pic>
                    <p:nvPicPr><p:cNvPr id="4" name="Picture"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr>
                    <p:blipFill>
                      <a:blip r:embed="rId3"/>
                      <a:srcRect l="10000" b="20000"/>
                      <a:stretch><a:fillRect/></a:stretch>
                    </p:blipFill>
                    <p:spPr>
                      <a:xfrm><a:off x="1000000" y="2000000"/><a:ext cx="3000000" cy="2000000"/></a:xfrm>
                    </p:spPr>
                  </p:pic>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent().toByteArray()
        files["ppt/slides/_rels/slide1.xml.rels"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
              <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/image1.png"/>
            </Relationships>
        """.trimIndent().toByteArray()
        files["ppt/media/image1.png"] = png
        files["ppt/slides/slide2.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld $ns>
              <p:cSld>
                <p:bg><p:bgPr><a:solidFill><a:srgbClr val="112233"/></a:solidFill></p:bgPr></p:bg>
                <p:spTree>
                  <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                  <p:grpSpPr/>
                  <p:graphicFrame>
                    <p:nvGraphicFramePr><p:cNvPr id="2" name="Table"/><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr>
                    <p:xfrm><a:off x="500000" y="500000"/><a:ext cx="3000000" cy="500000"/></p:xfrm>
                    <a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table">
                      <a:tbl>
                        <a:tblGrid><a:gridCol w="1000000"/><a:gridCol w="2000000"/></a:tblGrid>
                        <a:tr h="500000">
                          <a:tc>
                            <a:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang="en-US"/><a:t>A</a:t></a:r></a:p></a:txBody>
                            <a:tcPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill></a:tcPr>
                          </a:tc>
                          <a:tc>
                            <a:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang="en-US"/><a:t>B</a:t></a:r></a:p></a:txBody>
                            <a:tcPr/>
                          </a:tc>
                        </a:tr>
                      </a:tbl>
                    </a:graphicData></a:graphic>
                  </p:graphicFrame>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent().toByteArray()
        files["ppt/slides/slide3.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld $ns>
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                  <p:grpSpPr/>
                  <p:grpSp>
                    <p:nvGrpSpPr><p:cNvPr id="2" name="Group"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                    <p:grpSpPr>
                      <a:xfrm>
                        <a:off x="1000000" y="500000"/><a:ext cx="4000000" cy="2000000"/>
                        <a:chOff x="0" y="0"/><a:chExt cx="2000000" cy="1000000"/>
                      </a:xfrm>
                    </p:grpSpPr>
                    <p:sp>
                      <p:nvSpPr><p:cNvPr id="3" name="Square"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                      <p:spPr>
                        <a:xfrm><a:off x="500000" y="250000"/><a:ext cx="1000000" cy="500000"/></a:xfrm>
                        <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                        <a:solidFill><a:srgbClr val="00FF00"/></a:solidFill>
                      </p:spPr>
                    </p:sp>
                  </p:grpSp>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent().toByteArray()
        return zipOf(files)
    }
}
