package lt.manotv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import lt.manotv.data.Http
import lt.manotv.data.Repository

class App : Application(), ImageLoaderFactory {
    lateinit var repo: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        repo = Repository(this)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(Http.client)
            .crossfade(true)
            .build()
}
