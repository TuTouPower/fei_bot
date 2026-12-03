package com.aifei.agent.agent

import okhttp3.OkHttpClient
import java.util.UUID

/** Wires the pure runtime to on-device storage, a reused VLM client and execution seams. */
internal class LocalAgentController(
    private val store: LocalAgentStore,
    private val config: AgentConfig,
    private val frames: FrameSource,
    private val observer: UiObserver,
    private val actuator: Actuator,
    private val feedback: AgentFeedback,
    httpClient: OkHttpClient = VlmClient.defaultHttpClient(),
    private val stop: HardStopController = AgentStopHub.controller(),
) {
    private val vlmClient = VlmClient(config, httpClient, stop)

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
                notes = result.notes,
                noteProgress = result.noteProgress,
            )
        )
        return result
    }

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
            ): Decision = vlmClient.decide(goal, frame, observation, memory, step, frame.seq)
        },
        actuator = actuator,
        feedback = feedback,
        stop = stop,
        memory = { store.loadMemory().map { "${it.key}=${it.value}" } },
    )
}
