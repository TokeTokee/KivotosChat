package com.mrfeng.kivotoschat

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class AndroidOfficeCopyRegressionTest {
    @Test fun readsAndRecalculatesTheSameWorkbookOnAndroid() {
        val folder=RuntimeEnvironment.getApplication().cacheDir
        val source=File(folder,"原件.xlsx")
        val target=File(folder,"副本.xlsx")
        val ns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        val original=researchZip(mapOf(
            "xl/workbook.xml" to """<workbook xmlns="$ns" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="公式测试" r:id="rId1"/></sheets></workbook>""".toByteArray(),
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""".toByteArray(),
            "xl/worksheets/sheet1.xml" to """<worksheet xmlns="$ns"><sheetData><row r="1"><c r="A1"><v>10</v></c></row><row r="2"><c r="A2"><v>20</v></c></row><row r="3"><c r="A3"><f>SUM(A1:A2)</f><v>30</v></c></row></sheetData></worksheet>""".toByteArray()
        ))
        source.writeBytes(original)
        val name=officeWorkbookSheetNames(source).single()
        assertEquals("公式测试",name)
        editOfficeCopy(source,"xlsx",OfficeCopyPlan(kind="cell",sheet=name,cell="A2",value="30",recalculateAfterEdit=true),target)
        assertArrayEquals(original,source.readBytes())
        assertEquals("30",readOfficeCopyCell(target,name,"A2",1024*1024))
        ZipFile(target).use { zip ->
            val xml=zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).use{parseOfficeXml(it.readBytes())}
            val cells=xml.getElementsByTagNameNS(ns,"v")
            assertEquals(listOf("10","30","40"),List(cells.length){cells.item(it).textContent})
        }
    }

    @Test fun refusesUtf16DoctypeBeforeBuildingDom() {
        val xml="""<?xml version="1.0"?><!DOCTYPE workbook SYSTEM "file:///example"><workbook/>"""
        assertThrows(IllegalArgumentException::class.java){parseOfficeXml(xml.toByteArray(Charsets.UTF_16))}
    }
}

