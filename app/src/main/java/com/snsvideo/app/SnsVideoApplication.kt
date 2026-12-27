package com.snsvideo.app

import android.app.Application
import com.snsvideo.app.data.HistoryRepository
import com.snsvideo.app.data.SettingsRepository
import com.snsvideo.app.data.VideoDownloader
import com.snsvideo.app.network.GuestSessionManager
import com.snsvideo.app.network.NetworkClientProvider
import com.snsvideo.app.parser.VideoParseEngine
import com.snsvideo.app.update.AppUpdater

class SnsVideoApplication : Application() {
    lateinit var networkProvider: NetworkClientProvider
        private set
    lateinit var guestSessionManager: GuestSessionManager
        private set
    lateinit var parseEngine: VideoParseEngine
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var historyRepository: HistoryRepository
        private set
    lateinit var videoDownloader: VideoDownloader
        private set
    lateinit var appUpdater: AppUpdater
        private set

    override fun onCreate() {
        super.onCreate()
        networkProvider = NetworkClientProvider()
        guestSessionManager = GuestSessionManager(networkProvider)
        parseEngine = VideoParseEngine(networkProvider, guestSessionManager)
        settingsRepository = SettingsRepository(this)
        historyRepository = HistoryRepository(this)
        videoDownloader = VideoDownloader(this, networkProvider, historyRepository)
        appUpdater = AppUpdater(this, networkProvider)
    }
}
