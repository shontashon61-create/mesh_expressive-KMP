package ru.mesh.expressive.data.model

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import ru.mesh.expressive.util.MarkCalculatorEngine
import ru.mesh.expressive.util.VirtualMark

class MarkScaleTest {
    private fun mark(
        value: Int,
        raw: String = value.toString(),
        weight: Double = 1.0,
        scale: GradeScale = GradeScale.UNKNOWN,
        date: String = "2026-11-10",
        form: String? = null,
        isPoint: Boolean = false,
        pointDate: String? = null,
        id: String = "$raw-$date-$weight"
    ) = MarkItem(
        id = id,
        value = value,
        rawValue = raw,
        weight = weight,
        date = date,
        controlFormName = form,
        isPoint = isPoint,
        pointDate = pointDate,
        scale = scale
    )

    private fun assertNear(expected: Double, actual: Double) =
        assertTrue(abs(expected - actual) < 1e-9, "expected $expected, got $actual")

    // --- explicit scale from API ---

    @Test
    fun scaleIsReadOnlyFromExplicitGradeSystemType() {
        val five = Json.parseToJsonElement("""[{"grade_system_type":"five","grade":{"five":4.0,"hundred":80.0}}]""")
        val ten = Json.parseToJsonElement("""[{"grade_system_type":"ten","grade":{"five":4.0,"hundred":80.0}}]""")
        val noType = Json.parseToJsonElement("""[{"nmax":10.0,"grade":{"five":4.0}}]""")
        val conflict = Json.parseToJsonElement("""[{"grade_system_type":"five"},{"grade_system_type":"ten"}]""")
        assertEquals(GradeScale.FIVE, MarkScale.fromValuesJson(five))
        assertEquals(GradeScale.TEN, MarkScale.fromValuesJson(ten))
        assertEquals(GradeScale.UNKNOWN, MarkScale.fromValuesJson(noType))
        assertEquals(GradeScale.UNKNOWN, MarkScale.fromValuesJson(conflict))
        assertEquals(GradeScale.UNKNOWN, MarkScale.fromValuesJson(null))
        assertEquals(GradeScale.UNKNOWN, MarkScale.fromValuesJson(JsonPrimitive("five")))
    }

    @Test
    fun markDtoWithoutValuesStillParsesAndUnexpectedValuesShapeDoesNotBreakIt() {
        val json = Json { ignoreUnknownKeys = true }
        val plain = json.decodeFromString(MarkWithDateDTO.serializer(), """{"id":1,"value":"4"}""")
        val odd = json.decodeFromString(MarkWithDateDTO.serializer(), """{"id":2,"value":"8","values":"x"}""")
        val withScale = json.decodeFromString(
            MarkWithDateDTO.serializer(),
            """{"id":3,"value":"8","values":[{"grade_system_type":"ten"}]}"""
        )
        assertEquals(GradeScale.UNKNOWN, MarkScale.fromValuesJson(plain.values))
        assertEquals(GradeScale.UNKNOWN, MarkScale.fromValuesJson(odd.values))
        assertEquals(GradeScale.TEN, MarkScale.fromValuesJson(withScale.values))
    }

    // --- unknown scale: no guessing ---

    @Test
    fun oneSixToTenOrHighAverageDoNotSwitchScale() {
        val marks = listOf(mark(1), mark(4), mark(8))
        val avg = MarkScale.average(marks, weighted = true)
        assertEquals(GradeScale.UNKNOWN, avg.scale)
        assertEquals(0, avg.countedMarks)
        assertEquals(3, avg.droppedMarks)
        assertFalse(avg.hasValue)
        val summary = SubjectSummary(marks = marks, serverAverage = 7.5)
        assertEquals(GradeScale.UNKNOWN, summary.displayedAverage(true).scale)
    }

    @Test
    fun unknownScaleKeepsSixToTenMarksAndDisablesFivePointForecastAboveFive() {
        val summary = SubjectSummary(marks = listOf(mark(8), mark(9)))
        val shown = summary.displayedAverage(showWeighted = true)
        assertEquals(AverageSource.NONE, shown.source)
        assertEquals(listOf("8", "9"), summary.marks.map { it.rawValue })
        assertFalse(shown.hasValue)
        assertFalse(shown.allowsFivePointForecast)
    }

    @Test
    fun unknownScaleExpiredPointWithoutValueIsNotTurnedIntoTwo() {
        val expired = mark(0, raw = ".", isPoint = true, pointDate = "2020-01-01")
        val avg = MarkScale.average(listOf(mark(5), expired), weighted = false)
        assertFalse(avg.hasValue)
        assertEquals(2, avg.droppedMarks)
        assertTrue(avg.isPartial)
    }

    @Test
    fun unknownScaleBelowFiveDoesNotEnableForecast() {
        val subject = SubjectSummary(marks = listOf(mark(4), mark(5)), serverAverage = 4.5)
        val shown = subject.displayedAverage(showWeighted = true)
        assertEquals(GradeScale.UNKNOWN, shown.scale)
        assertFalse(shown.allowsFivePointForecast)

        val result = MarkCalculatorEngine.calculate(
            subject = subject,
            existingMarks = MarkCalculatorEngine.buildInitialExistingMarks(subject),
            virtualMarks = emptyList(),
            showWeighted = true,
            limits = RoundingLimits()
        )
        assertFalse(result.fivePointForecast)
        assertEquals(0, result.simFinalMark)
        assertTrue(result.goalHints.isEmpty())
    }

    @Test
    fun explicitFivePointSettingEnablesForecastWithoutMarkScaleData() {
        val oldScale = MarkScale.userScale
        try {
            MarkScale.userScale = GradeScale.FIVE
            val subject = SubjectSummary(marks = emptyList(), serverAverage = 4.5)
            assertEquals(GradeScale.FIVE, subject.displayedAverage(showWeighted = true).scale)
            assertTrue(subject.displayedAverage(showWeighted = true).allowsFivePointForecast)
            val result = MarkCalculatorEngine.calculate(
                subject = subject,
                existingMarks = emptyList(),
                virtualMarks = emptyList(),
                showWeighted = true,
                limits = RoundingLimits()
            )
            assertTrue(result.fivePointForecast)
        } finally {
            MarkScale.userScale = oldScale
        }
    }

    // --- confirmed five-point scale: existing rules ---

    @Test
    fun fivePointScaleKeepsExistingRules() {
        val f = GradeScale.FIVE
        val activePoint = mark(0, raw = ".", isPoint = true, pointDate = "2099-01-01", scale = f)
        val expiredPoint = mark(0, raw = ".", isPoint = true, pointDate = "2020-01-01", scale = f)
        val marks = listOf(mark(5, scale = f), mark(4, scale = f, weight = 2.0), activePoint, expiredPoint)
        val avg = MarkScale.average(marks, weighted = true)
        // 5*1 + 4*2 + 2*1 (expired point) = 15 over weight 4
        assertNear(15.0 / 4.0, avg.value)
        assertEquals(1, avg.pendingPoints)
        assertFalse(avg.isPartial)
        assertEquals(GradeScale.FIVE, avg.scale)
    }

    @Test
    fun fivePointScaleOutOfRangeMarkIsReportedAsPartial() {
        val avg = MarkScale.average(listOf(mark(5, scale = GradeScale.FIVE), mark(1, scale = GradeScale.FIVE)), weighted = false)
        assertNear(5.0, avg.value)
        assertTrue(avg.isPartial)
    }

    // --- confirmed ten-point scale ---

    @Test
    fun tenPointScaleCountsOneToTenWithWeights() {
        val t = GradeScale.TEN
        val marks = listOf(mark(8, weight = 2.0, scale = t), mark(10, scale = t), mark(1, scale = t))
        val weighted = MarkScale.average(marks, weighted = true)
        assertNear((16.0 + 10.0 + 1.0) / 4.0, weighted.value)
        assertFalse(weighted.isPartial)
        val arithmetic = MarkScale.average(marks, weighted = false)
        assertNear(19.0 / 3.0, arithmetic.value)
        val shown = SubjectSummary(marks = marks).displayedAverage(true)
        assertEquals(GradeScale.TEN, shown.scale)
        assertFalse(shown.allowsFivePointForecast)
    }

    @Test
    fun tenPointExpiredPointWithoutValueIsDropped() {
        val t = GradeScale.TEN
        val expired = mark(0, raw = ".", isPoint = true, pointDate = "2020-01-01", scale = t)
        val avg = MarkScale.average(listOf(mark(9, scale = t), expired), weighted = false)
        assertNear(9.0, avg.value)
        assertTrue(avg.isPartial)
    }

    @Test
    fun mixedExplicitScalesGiveNoLocalAverage() {
        val avg = MarkScale.average(listOf(mark(5, scale = GradeScale.FIVE), mark(9, scale = GradeScale.TEN)), weighted = true)
        assertTrue(avg.mixedScales)
        assertFalse(avg.hasValue)
    }

    // --- suffixed marks ---

    @Test
    fun suffixedMarksAreKeptForDisplayButNotCounted() {
        val minus = mark(0, raw = "4-")
        val plus = mark(0, raw = "5+")
        val slash = mark(0, raw = "4/5")
        val avg = MarkScale.average(listOf(mark(4, scale = GradeScale.FIVE), minus, plus, slash), weighted = true)
        assertNear(4.0, avg.value)
        assertEquals(3, avg.droppedMarks)
        assertTrue(avg.isPartial)
        assertEquals("4-", minus.rawValue)
        assertEquals("4/5", slash.rawValue)
        val shown = SubjectSummary(marks = listOf(mark(4, scale = GradeScale.FIVE), minus)).displayedAverage(true)
        assertTrue(shown.isPartial)
        assertEquals(1, shown.countedMarks)
        assertEquals(1, shown.droppedMarks)
    }

    @Test
    fun textMarksAreNotNumericAndDoNotMakeAveragePartial() {
        val avg = MarkScale.average(listOf(mark(5, scale = GradeScale.FIVE), mark(0, raw = "зач")), weighted = true)
        assertNear(5.0, avg.value)
        assertFalse(avg.isPartial)
    }

    // --- server vs local ---

    @Test
    fun serverAverageIsShownAsServerInWeightedMode() {
        val summary = SubjectSummary(marks = listOf(mark(5, scale = GradeScale.FIVE), mark(3, scale = GradeScale.FIVE)), serverAverage = 4.25)
        val weighted = summary.displayedAverage(showWeighted = true)
        assertEquals(AverageSource.SERVER, weighted.source)
        assertNear(4.25, weighted.value)
        val arithmetic = summary.displayedAverage(showWeighted = false)
        assertEquals(AverageSource.LOCAL, arithmetic.source)
        assertNear(4.0, arithmetic.value)
    }

    @Test
    fun noServerAndNoCountableMarksMeansNoAverage() {
        val shown = SubjectSummary(marks = listOf(mark(0, raw = "4-"))).displayedAverage(true)
        assertEquals(AverageSource.NONE, shown.source)
        assertFalse(shown.hasValue)
    }

    // --- filters do not change scale ---

    @Test
    fun periodAndWorkTypeFiltersKeepPerMarkScale() {
        val t = GradeScale.TEN
        val marks = listOf(
            mark(9, scale = t, date = "2026-09-10", form = "Контрольная"),
            mark(7, scale = t, date = "2026-11-10", form = "Домашняя"),
            mark(4, date = "2026-11-12", form = "Домашняя")
        )
        val byPeriod = marks.filter { it.date in "2026-11-01".."2026-12-31" }
        val byForm = marks.filter { it.controlFormName == "Контрольная" }
        assertEquals(GradeScale.TEN, MarkScale.scaleOf(byPeriod))
        assertEquals(GradeScale.TEN, MarkScale.scaleOf(byForm))
        assertEquals(listOf(GradeScale.TEN, GradeScale.UNKNOWN), byPeriod.map { it.scale })
        assertNear(9.0, MarkScale.average(byForm, weighted = true).value)
    }

    // --- calculator ---

    @Test
    fun calculatorBaseMatchesSimulationWhenNothingChanged() {
        val subject = SubjectSummary(marks = listOf(mark(5, scale = GradeScale.FIVE), mark(4, scale = GradeScale.FIVE), mark(4, scale = GradeScale.FIVE)), serverAverage = 3.9)
        val result = MarkCalculatorEngine.calculate(
            subject = subject,
            existingMarks = MarkCalculatorEngine.buildInitialExistingMarks(subject),
            virtualMarks = emptyList(),
            showWeighted = true,
            limits = RoundingLimits()
        )
        assertNear(13.0 / 3.0, result.baseAverage)
        assertNear(result.baseAverage, result.simAverage)
        assertNear(0.0, result.delta)
        assertTrue(result.fivePointForecast)
        assertEquals(4, result.simFinalMark)
    }

    @Test
    fun calculatorDoesNotApplyFivePointForecastToTenPointScale() {
        val t = GradeScale.TEN
        val subject = SubjectSummary(marks = listOf(mark(9, scale = t), mark(4, scale = t), mark(0, raw = "5+", scale = t)))
        val result = MarkCalculatorEngine.calculate(
            subject = subject,
            existingMarks = MarkCalculatorEngine.buildInitialExistingMarks(subject),
            virtualMarks = emptyList(),
            showWeighted = false,
            limits = RoundingLimits()
        )
        assertNear(6.5, result.simAverage)
        assertFalse(result.fivePointForecast)
        assertEquals(0, result.simFinalMark)
        assertTrue(result.goalHints.isEmpty())
        assertNull(result.safetyMargin)
        assertEquals(1, result.droppedMarksCount)
        assertEquals(GradeScale.TEN, result.scale)
    }

    @Test
    fun unknownScaleAndBadWeightsAreNotCountedAsValidMarks() {
        val marks = listOf(mark(10, scale = GradeScale.TEN), mark(3), mark(8, scale = GradeScale.TEN, weight = 0.0))
        val average = MarkScale.average(marks, weighted = true)
        assertNear(10.0, average.value)
        assertEquals(1, average.countedMarks)
        assertEquals(2, average.droppedMarks)
        assertTrue(average.isPartial)
        val unknown = SubjectSummary(marks = listOf(mark(8)), serverAverage = 6.8)
        assertEquals(AverageSource.SERVER, unknown.displayedAverage(true).source)
        assertFalse(unknown.localAverage(false).hasValue)
        assertFalse(SubjectSummary(averageMark = 4.1).displayedAverage(true).hasValue)
    }

    @Test
    fun calculatorHonorsSelectedTenPointScaleAndRejectsMixedScales() {
        val previous = MarkScale.userScale
        val subject = SubjectSummary(marks = listOf(mark(3, scale = GradeScale.FIVE), mark(10, scale = GradeScale.TEN)))
        fun simulate() = MarkCalculatorEngine.calculate(
            subject, MarkCalculatorEngine.buildInitialExistingMarks(subject), emptyList(), true, RoundingLimits()
        )
        try {
            MarkScale.userScale = GradeScale.UNKNOWN
            assertNear(0.0, simulate().simAverage)
            assertTrue(MarkCalculatorEngine.choices(GradeScale.UNKNOWN).isEmpty())
            MarkScale.userScale = GradeScale.TEN
            assertNear(6.5, simulate().simAverage)
            assertEquals((10 downTo 1).toList(), MarkCalculatorEngine.choices(simulate().scale))
            assertEquals(listOf(5, 4, 3, 2), MarkCalculatorEngine.choices(GradeScale.FIVE))
        } finally {
            MarkScale.userScale = previous
        }
    }

    @Test
    fun serverOnlyAverageDoesNotBecomeOneInventedMark() {
        val oldScale = MarkScale.userScale
        try {
            MarkScale.userScale = GradeScale.FIVE
            val result = MarkCalculatorEngine.calculate(
                SubjectSummary(serverAverage = 3.6), emptyList(), listOf(VirtualMark(1, 5, 2.0)), true, RoundingLimits()
            )
            assertTrue(result.serverOnly)
            assertNear(3.6, result.baseAverage)
            assertNear(3.6, result.simAverage)
            assertNear(0.0, result.totalWeight)
            assertTrue(result.goalHints.isEmpty())
            assertNull(result.safetyMargin)
        } finally {
            MarkScale.userScale = oldScale
        }
    }

    @Test
    fun emptySubjectWithoutServerCanStillSimulateFirstMarks() {
        val oldScale = MarkScale.userScale
        try {
            MarkScale.userScale = GradeScale.TEN
            val result = MarkCalculatorEngine.calculate(
                SubjectSummary(), emptyList(), listOf(VirtualMark(1, 3, 1.0), VirtualMark(2, 10, 1.0)),
                false, RoundingLimits()
            )
            assertFalse(result.serverOnly)
            assertNear(6.5, result.simAverage)
        } finally {
            MarkScale.userScale = oldScale
        }
    }

    @Test
    fun invalidVirtualMarksAreReportedAndExcludedFromTheWeight() {
        val subject = SubjectSummary(marks = listOf(mark(4, scale = GradeScale.FIVE, weight = 1.5)))
        val result = MarkCalculatorEngine.calculate(
            subject, MarkCalculatorEngine.buildInitialExistingMarks(subject),
            listOf(VirtualMark(1, 10, 1.0), VirtualMark(2, 5, Double.NaN)), true, RoundingLimits()
        )
        assertNear(4.0, result.simAverage)
        assertNear(1.5, result.totalWeight)
        assertEquals(2, result.droppedMarksCount)
    }
}
