package io.github.daniel3886.rootadblocker

import android.app.Application
import com.topjohnwu.superuser.Shell

class App : Application() {

    companion object {
        init {
            // Configure the root shell before anything asks for it. The timeout
            // is how long to wait for the user to answer the root prompt.
            Shell.setDefaultBuilder(Shell.Builder.create().setTimeout(15))
        }
    }
}
