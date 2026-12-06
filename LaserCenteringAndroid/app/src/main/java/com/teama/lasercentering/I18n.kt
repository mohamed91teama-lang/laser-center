package com.teama.lasercentering

object I18n {
    data class Texts(
        val title: String,
        val header: String,
        val settingsBtn: String,
        val settingsClose: String,
        val language: String,
        val camera: String,
        val maskPreview: String,
        val laserPower: String,
        val filterSection: String,
        val centering: String,
        val saturation: String,
        val minArea: String,
        val roundness: String,
        val filterCheck: String,
        val roiRadius: String,
        val deadband: String,
        val liveData: String,
        val credit: String,
        val phone: String,
        val noLaser: String,
        val waitingCam: String,
        val noCam: String,
        val camDisconnected: String,
        val blobs: String,
        val selectCam: String
    )

    val AR = Texts(
        title = "الليزر — دليل السنترة",
        header = "🎯  دليل الليزر",
        settingsBtn = "⚙  الإعدادات",
        settingsClose = "✕  إغلاق",
        language = "🌐  اللغة",
        camera = "📷  الكاميرا (OTG)",
        maskPreview = "🔍  معاينة الليزر",
        laserPower = "⚡  قوة الليزر",
        filterSection = "🧹  إزالة التشوهات",
        centering = "🎯  السنترة",
        saturation = "التشبع",
        minArea = "أقل مساحة",
        roundness = "الاستدارة",
        filterCheck = "تفعيل فلتر الاستدارة",
        roiRadius = "نصف قطر ROI",
        deadband = "التسامح",
        liveData = "📊  البيانات المباشرة",
        credit = "تصميم المهندس محمد طعيمه",
        phone = "📞  01093087546",
        noLaser = "لا يوجد ليزر داخل ROI",
        waitingCam = "في انتظار كاميرا OTG...",
        noCam = "No OTG Camera",
        camDisconnected = "Camera Disconnected",
        blobs = "النقاط",
        selectCam = "توصيل / إعادة فتح الكاميرا"
    )

    val EN = Texts(
        title = "Laser Centering — Screw Guide",
        header = "🎯  LASER GUIDE",
        settingsBtn = "⚙  Settings",
        settingsClose = "✕  Close",
        language = "🌐  Language",
        camera = "📷  Camera (OTG)",
        maskPreview = "🔍  Laser Preview",
        laserPower = "⚡  Laser Power",
        filterSection = "🧹  De-noising",
        centering = "🎯  Centering",
        saturation = "Saturation",
        minArea = "Min Area",
        roundness = "Roundness",
        filterCheck = "Enable roundness filter",
        roiRadius = "ROI Radius",
        deadband = "Deadband",
        liveData = "📊  LIVE DATA",
        credit = "Designed by Eng. Mohamed Teama",
        phone = "📞  01093087546",
        noLaser = "No laser in ROI",
        waitingCam = "Waiting for OTG camera...",
        noCam = "No OTG Camera",
        camDisconnected = "Camera Disconnected",
        blobs = "Blobs",
        selectCam = "Connect / Reopen Camera"
    )

    fun get(lang: String): Texts = if (lang == "ar") AR else EN
}
