package com.crusher.basscontrol

import android.app.Application
import com.crusher.basscontrol.data.PresetRepository
import com.crusher.basscontrol.service.CrusherServiceController

class CrusherApplication : Application() {

    lateinit var presetRepository: PresetRepository
        private set

    lateinit var serviceController: CrusherServiceController
        private set

    override fun onCreate() {
        super.onCreate()
        presetRepository = PresetRepository(this)
        serviceController = CrusherServiceController(this)
    }
}
