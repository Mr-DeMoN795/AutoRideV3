package com.example.data

import kotlinx.coroutines.flow.Flow

class ConfigRepository(private val configDao: ConfigDao) {
    val allConfigs: Flow<List<ClickConfig>> = configDao.getAllConfigs()
    val activeConfigFlow: Flow<ClickConfig?> = configDao.getActiveConfigFlow()

    fun getTargetsForConfigFlow(configId: Int): Flow<List<ClickTarget>> {
        return configDao.getTargetsForConfigFlow(configId)
    }

    suspend fun getActiveConfig(): ClickConfig? {
        return configDao.getActiveConfig()
    }

    suspend fun getTargetsForConfig(configId: Int): List<ClickTarget> {
        return configDao.getTargetsForConfig(configId)
    }

    suspend fun insertConfig(config: ClickConfig): Long {
        return configDao.insertConfig(config)
    }

    suspend fun insertTarget(target: ClickTarget): Long {
        return configDao.insertTarget(target)
    }

    suspend fun deleteConfig(config: ClickConfig) {
        configDao.deleteConfig(config)
    }

    suspend fun selectActiveConfig(configId: Int) {
        configDao.selectActiveConfig(configId)
    }

    suspend fun saveTargets(configId: Int, targets: List<ClickTarget>) {
        configDao.clearTargetsForConfig(configId)
        val sanitizedTargets = targets.mapIndexed { index, target ->
            target.copy(id = 0, configId = configId, orderIndex = index + 1)
        }
        configDao.insertTargets(sanitizedTargets)
    }
}
