package org.octopusden.octopus.automation.teamcity.buildchain

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class BuildChainRequestTest {
    @Test
    fun rejectsBlankValues() {
        Assertions.assertThrows(IllegalArgumentException::class.java) { BuildChainRequest(" ", "component", "1.0") }
        Assertions.assertThrows(IllegalArgumentException::class.java) { BuildChainRequest("Parent", "", "1.0") }
        Assertions.assertThrows(IllegalArgumentException::class.java) { BuildChainRequest("Parent", "component", "\t") }
    }

    /** The CLI trims its options; a library caller must not get a TeamCity project named "component ". */
    @Test
    fun rejectsSurroundingWhitespace() {
        val e = Assertions.assertThrows(IllegalArgumentException::class.java) { BuildChainRequest("Parent", "component ", "1.0") }
        Assertions.assertEquals("componentName has leading or trailing whitespace: 'component '", e.message)
        Assertions.assertThrows(IllegalArgumentException::class.java) { BuildChainRequest(" Parent", "component", "1.0") }
        Assertions.assertThrows(IllegalArgumentException::class.java) { BuildChainRequest("Parent", "component", "1.0\n") }
    }

    @Test
    fun acceptsTrimmedValues() {
        Assertions.assertEquals("component", BuildChainRequest("Parent", "component", "1.0").componentName)
    }

    @Test
    fun rejectsInvalidStageNames() {
        Assertions.assertEquals(2, request(listOf("QA", "UAT")).extraStages.size)
        listOf(listOf(" "), listOf("UAT "), listOf("UAT", "QA", "UAT"), listOf("RC")).forEach { names ->
            Assertions.assertThrows(IllegalArgumentException::class.java) { request(names) }
        }
    }

    @Test
    fun rejectsInvalidStageOrder() {
        val names = listOf("QA", "UAT")
        val reordered = listOf("COMPILE", "UAT", "QA", "RC", "RELEASE")
        Assertions.assertEquals(reordered, request(names, reordered).stageLine)
        Assertions.assertEquals(listOf("COMPILE", "QA", "UAT", "RC", "RELEASE"), request(names).stageLine)
        val beforeCompile = listOf("QA", "COMPILE", "UAT", "RC", "RELEASE")
        Assertions.assertEquals(beforeCompile, request(names, beforeCompile).stageLine)
        listOf(
            listOf("QA", "UAT", "RC", "COMPILE", "RELEASE"),
            listOf("RC", "COMPILE", "QA", "UAT", "RELEASE"),
            listOf("COMPILE", "QA", "UAT", "RELEASE", "RC"),
            listOf("COMPILE", "QA", "RC", "RELEASE"),
            listOf("COMPILE", "QA", "UAT", "RC"),
            listOf("COMPILE", "QA", "UAT", "OTHER", "RC", "RELEASE"),
            listOf("COMPILE", "QA", "UAT", "UAT", "RC", "RELEASE"),
        ).forEach { order ->
            Assertions.assertThrows(IllegalArgumentException::class.java, { request(names, order) }, order.toString())
        }
    }

    @Test
    fun rejectsStagesAfterRelease() {
        val names = listOf("QA", "PROD")
        val e = Assertions.assertThrows(IllegalArgumentException::class.java) {
            request(names, listOf("COMPILE", "QA", "RC", "RELEASE", "PROD"))
        }
        Assertions.assertTrue(e.message!!.contains("'PROD'"), e.message)
        Assertions.assertTrue(e.message!!.contains("after RELEASE"), e.message)
    }

    @Test
    fun rejectsInvalidParametersFrom() {
        val order = listOf("COMPILE", "QA", "RC", "PROD", "RELEASE")
        Assertions.assertEquals(2, requestWith(order, "QA", "COMPILE").extraStages.size)
        Assertions.assertEquals(2, requestWith(order, "PROD", "RC").extraStages.size)
        val beforeCompile = listOf("QA", "COMPILE", "RC", "PROD", "RELEASE")
        listOf("COMPILE", "RC").forEach { source ->
            val e = Assertions.assertThrows(IllegalArgumentException::class.java, { requestWith(beforeCompile, "QA", source) }, source)
            Assertions.assertTrue(e.message!!.contains("not before it"), e.message)
        }
        listOf("QA" to "OTHER", "QA" to "RELEASE", "QA" to "RC", "QA" to "PROD", "QA" to "QA", "PROD" to "RELEASE")
            .forEach { (stage, source) ->
                Assertions.assertThrows(IllegalArgumentException::class.java, { requestWith(order, stage, source) }, "$stage from $source")
            }
    }

    @Test
    fun rejectsInvalidParameterNames() {
        listOf("", " ", "A B", "A%B", "%dep.x.A%", "A\n").forEach { name ->
            val e = Assertions.assertThrows(
                IllegalArgumentException::class.java,
                { request(listOf("QA")).copy(extraStages = listOf(ExtraStage("QA", parametersFrom = mapOf("COMPILE" to listOf(name))))) },
                "'$name'",
            )
            Assertions.assertTrue(e.message!!.contains("'QA'") && e.message!!.contains("'$name'"), e.message)
        }
        Assertions.assertEquals(
            1,
            request(listOf("QA"))
                .copy(extraStages = listOf(ExtraStage("QA", parametersFrom = mapOf("COMPILE" to listOf("a.B_c-1")))))
                .extraStages.size,
        )
    }

    private fun requestWith(
        order: List<String>,
        stage: String,
        source: String,
    ) = BuildChainRequest(
        "Parent",
        "component",
        "1.0",
        extraStages = listOf("QA", "PROD").map {
            ExtraStage(it, parametersFrom = if (it == stage) mapOf(source to listOf("BUILD_VERSION")) else emptyMap())
        },
        stageOrder = order,
    )

    private fun request(
        stageNames: List<String>,
        stageOrder: List<String>? = null,
    ) = BuildChainRequest("Parent", "component", "1.0", extraStages = stageNames.map { ExtraStage(it) }, stageOrder = stageOrder)
}
