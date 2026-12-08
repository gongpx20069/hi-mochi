package com.example.mochi_pet.core.agent

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

class AgentExecutionCheckpoint(
    val authorize: () -> Unit = {},
    val awaitTurn: suspend () -> Unit,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AgentExecutionCheckpoint>
}
