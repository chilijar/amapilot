package com.amapilot.map

import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.core.PoiItem
import org.junit.Assert.assertEquals
import org.junit.Test

class PoiSearcherTest {

    @Test
    fun `normal province city district snippet`() {
        assertEquals(
            "河北省廊坊市广阳区解放道街道新华路43号",
            PoiSearcher.fullAddress("河北省", "廊坊市", "广阳区", "解放道街道新华路43号")
        )
    }

    @Test
    fun `municipality city equals province`() {
        assertEquals(
            "北京市东城区王府井大街301号",
            PoiSearcher.fullAddress("北京市", "北京市", "东城区", "王府井大街301号")
        )
    }

    @Test
    fun `snippet already contains full prefix`() {
        assertEquals(
            "北京市东城区王府井大街301号",
            PoiSearcher.fullAddress("北京市", "北京市", "东城区", "北京市东城区王府井大街301号")
        )
    }

    @Test
    fun `snippet starts with district`() {
        assertEquals(
            "北京市东城区王府井大街301号",
            PoiSearcher.fullAddress("北京市", "北京市", "东城区", "东城区王府井大街301号")
        )
    }

    @Test
    fun `blank snippet yields prefix only`() {
        assertEquals(
            "河北省廊坊市",
            PoiSearcher.fullAddress("河北省", "廊坊市", "", "")
        )
    }

    @Test
    fun `blank parts are skipped`() {
        assertEquals(
            "廊坊市解放道",
            PoiSearcher.fullAddress("", "廊坊市", "", "解放道")
        )
    }

    // ---- normalizePois：结果归一（重复 POI 去重 + 空 id 坐标回退） ----
    // 背景：高德结果含同一 POI 重复条目，搜索结果列表以 id 为 LazyColumn key，
    // 重复项在滚动组合到该条目时抛 Key was already used 闪退（2026-12 真机实录）。

    @Test
    fun `duplicate poi ids are deduped keeping first`() {
        val out = PoiSearcher.normalizePois(
            listOf(
                poiItem("B0MG7SH931", "A", 39.9000, 116.4000),
                poiItem("B000A8UIN9", "B", 39.9100, 116.4100),
                poiItem("B0MG7SH931", "A 重复条目", 39.9200, 116.4200)
            )
        )
        assertEquals(listOf("B0MG7SH931", "B000A8UIN9"), out.map { it.id })
    }

    @Test
    fun `blank id falls back to coordinate key`() {
        val out = PoiSearcher.normalizePois(
            listOf(poiItem(null, "A", 39.1234, 116.5678), poiItem("", "B", 39.8765, 116.4321))
        )
        assertEquals(listOf("39.1234_116.5678", "39.8765_116.4321"), out.map { it.id })
    }

    @Test
    fun `blank ids at same coordinates collapse to one entry`() {
        val out = PoiSearcher.normalizePois(
            listOf(poiItem(null, "A", 39.1000, 116.1000), poiItem("", "B", 39.1000, 116.1000))
        )
        assertEquals(1, out.size)
    }

    private fun poiItem(id: String?, title: String, lat: Double, lng: Double): PoiItem =
        PoiItem(id, LatLonPoint(lat, lng), title, "snippet")
}
