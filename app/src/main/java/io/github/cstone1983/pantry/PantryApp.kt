package io.github.cstone1983.pantry

import android.app.Application
import io.github.cstone1983.pantry.data.ImageStore
import io.github.cstone1983.pantry.data.PantryDatabase
import io.github.cstone1983.pantry.data.PantryRepository
import io.github.cstone1983.pantry.lookup.ProductLookup
import io.github.cstone1983.pantry.sync.AuthManager
import io.github.cstone1983.pantry.sync.SyncManager
import io.github.cstone1983.pantry.work.ExpiryWorker

class PantryApp : Application() {
  val database: PantryDatabase by lazy { PantryDatabase.open(this) }
  val repository: PantryRepository by lazy { PantryRepository(database) }
  val settings: Settings by lazy { Settings(this) }
  val images: ImageStore by lazy { ImageStore(this) }
  val auth: AuthManager by lazy { AuthManager(this) }
  val sync: SyncManager by lazy { SyncManager(database, repository, images, auth) { settings.serverUrl } }
  val lookup: ProductLookup by lazy { ProductLookup(server = { code -> sync.lookup(code) }) }

  override fun onCreate() {
    super.onCreate()
    ExpiryWorker.createChannel(this)
    runCatching { ExpiryWorker.schedule(this, settings) }
    runCatching { sync.start() }
  }
}
