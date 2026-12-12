package app.neatscan

import android.app.Application
import app.neatscan.data.Repository
import app.neatscan.data.Settings
import app.neatscan.export.Exporter
import app.neatscan.imaging.Renderer
import app.neatscan.imaging.Scanner
import org.opencv.android.OpenCVLoader

class NeatScanApp : Application() {
    lateinit var repo: Repository; private set
    lateinit var settings: Settings; private set
    lateinit var renderer: Renderer; private set
    lateinit var scanner: Scanner; private set
    lateinit var exporter: Exporter; private set

    override fun onCreate() {
        super.onCreate()
        OpenCVLoader.initLocal()
        repo = Repository(this)
        settings = Settings(this)
        renderer = Renderer(repo)
        scanner = Scanner(this, repo, settings, renderer)
        exporter = Exporter(this, renderer)
    }
}
