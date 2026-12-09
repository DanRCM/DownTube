package com.example.downtube

import android.app.Application
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.Localization

class AppDownloader : Application() {
    override fun onCreate() {
        super.onCreate()

        // Creamos una localización por defecto (Ej: Gran Bretaña, Inglés)
        val localization = Localization("GB", "en")

        // Inicializamos NewPipe pasándole el descargador y la localización
        NewPipe.init(CustomDownloader(), localization)
    }
}