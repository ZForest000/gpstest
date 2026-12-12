package com.example.gpstest.domain.model

/**
 * dumpsys location GNSS 节解析结果。
 * @property avgBasebandCn0 所有跟踪卫星的平均基带 CN0（需 root/Shizuku 访问）
 * @property measurementCount 每秒原始 GNSS 测量值数量
 * @property usedInFixConstellations 参与定位解算的星座列表
 */
data class DumpsysGnssData(
    val avgBasebandCn0: Float?,
    val measurementCount: Int,
    val usedInFixConstellations: List<String>,
)
