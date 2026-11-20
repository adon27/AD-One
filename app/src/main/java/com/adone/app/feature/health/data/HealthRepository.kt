package com.adone.app.feature.health.data

import com.adone.app.core.database.dao.HealthMetricDao
import com.adone.app.core.database.dao.WorkoutDao
import com.adone.app.core.database.entity.HealthMetric
import com.adone.app.core.database.entity.Workout
import com.adone.app.core.datastore.Settings
import com.adone.app.core.datastore.SettingsStore
import com.adone.app.core.di.AppContainer
import kotlinx.coroutines.flow.Flow

class HealthRepository(
    private val metrics: HealthMetricDao,
    private val workouts: WorkoutDao,
    private val settings: SettingsStore,
) {
    constructor(c: AppContainer) : this(c.db.healthMetricDao(), c.db.workoutDao(), c.settings)

    fun observeMetrics(): Flow<List<HealthMetric>> = metrics.observeAll()
    fun observeWorkouts(): Flow<List<Workout>> = workouts.observeAll()
    fun observeSettings(): Flow<Settings> = settings.settings

    suspend fun saveMetric(metric: HealthMetric) = metrics.save(metric)
    suspend fun deleteMetric(id: String) = metrics.softDelete(id)

    suspend fun saveWorkout(workout: Workout) = workouts.save(workout)
    suspend fun deleteWorkout(id: String) = workouts.softDelete(id)

    suspend fun setGoals(waterMl: Int, steps: Int, sleepHours: Int) {
        settings.setWaterGoal(waterMl)
        settings.setStepsGoal(steps)
        settings.setSleepGoal(sleepHours)
    }
}
