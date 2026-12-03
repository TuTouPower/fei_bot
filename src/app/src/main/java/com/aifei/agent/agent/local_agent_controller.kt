package com.aifei.agent.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

/** Wires the pure runtime to on-device storage, VLM and the execution seams. */
internal class LocalAgentController(
    private val store: LocalAgentStore,
    private val config: AgentConfig,
    private val frames: FrameSource,
    private val observer: UiObserver,
    private val actuator: Actuator,
    private val feedback: AgentFeedback,
    private val scope: CoroutineScope,
) {
    private val stop = AgentStopHub.controller()

    fun startGoal(goal: String) {
        scope.launch(Dispatchers.IO) {
            runGoalBlocking(goal)
        }
    }

    internal fun runGoalBlocking(goal: String): RunResult {
        val result = runtime().run(goal)
        store.append(
            TaskRecord(
                id = UUID.randomUUID().toString(),
                goal = goal,
                status = result.status,
                reply = result.reply,
                steps = result.stepsExecuted,
                createdAtMs = System.currentTimeMillis(),
            )
        )
        store.cleanupScreenshots()
        return result
    }

    fun hardStop() {
        runtime().stopAndRelease()
    }

    fun reset() = stop.reset()

    private fun runtime(): LocalAgentRuntime = LocalAgentRuntime(
        config = AgentRunConfig(
            maxSteps = config.maxSteps,
            stuckThreshold = config.stuckThreshold,
        ),
        frames = frames,
        observer = observer,
        decider = object : Decider {
            override fun decide(
                goal: String,
                frame: AgentFrame,
                observation: ObservationView,
                memory: List<String>,
                step: Int,
            ): Decision = VlmClient(config, stop = stop).decide(goal, frame, observation, memory, step, frame.seq)
        },
        actuator = actuator,
        feedback = feedback,
        stop = stop,
        memory = { store.loadMemory().map { "${it.key}=${it.value}" } },
    )

    /** Exposed for the notification/voice cancel entry points. */
    fun isStopped(): Boolean = stop.isStopped()

}
