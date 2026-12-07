package com.deehem.gpawhiz.service

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.deehem.gpawhiz.data.Course
import com.deehem.gpawhiz.data.Semester
import com.deehem.gpawhiz.data.StudentProfile
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val PAGE_WIDTH = 595
private const val PAGE_HEIGHT = 842
private const val MARGIN = 44f
private const val RIGHT_EDGE = PAGE_WIDTH - 44f
private const val CONTENT_BOTTOM = 772f

private val BRAND_BLUE = Color.parseColor("#2B5896")
private val TEXT_DARK = Color.parseColor("#1E293B")
private val TEXT_GREY = Color.parseColor("#64748B")
private val PANEL_LIGHT = Color.parseColor("#F8FAFC")
private val BORDER_LIGHT = Color.parseColor("#E2E8F0")
private val GRID_LIGHT = Color.parseColor("#E8EDF3")
private val CHART_FILL = Color.parseColor("#EAF1FB")
private val GOAL_AMBER = Color.parseColor("#B45309")
private val UP_GREEN = Color.parseColor("#15803D")
private val DOWN_RED = Color.parseColor("#B3261E")

/**
 * Builds a light, print-friendly A4 progress report containing the CGPA progression
 * chart, the grade distribution and the underlying term-by-term data.
 *
 * Every value is read from the same sources the dashboard cards use
 * (GpaCalcService and the Course/Semester rows), so the PDF matches the app.
 */
object ProgressReportPdfGenerator {

    private data class TermPoint(
        val semester: Semester,
        val termGpa: Double,
        val cgpa: Double,
        val change: Double?
    )

    private data class TableRow(
        val semester: Semester,
        val termGpa: Double,
        val units: Int,
        val courses: Int,
        val cgpa: Double,
        val change: Double?
    )

    private data class GradeSlice(
        val letter: String,
        val count: Int,
        val percentage: Double,
        val color: Int
    )

    fun generate(
        student: StudentProfile,
        semesters: List<Semester>,
        allCourses: List<Course>,
        outputStream: OutputStream
    ) {
        val document = PdfDocument()
        try {
            val state = PageState(document, student.fullName.ifBlank { "Student" })
            state.begin()

            val paints = Paints()
            val sortedSemesters = semesters.sortedBy { it.rank }
            val gradedCourses = allCourses.filter { isGraded(it.grade) }

            val cgpa = GpaCalcService.calculateCgpa(semesters, allCourses)
            val creditsEarned = GpaCalcService.calculateCreditsCompleted(allCourses)
            val creditsAttempted = GpaCalcService.calculateCreditsAttempted(allCourses)
            val requiredCredits = student.totalRequiredCredits

            val completedSemesters = sortedSemesters.filter { sem ->
                gradedCourses.any { it.semesterId == sem.id }
            }

            val points = buildPoints(completedSemesters, allCourses)
            val tableRows = buildTableRows(sortedSemesters, allCourses)
            val letters = gradeLetters(student.gradingScale)
            val colors = gradeColors(student.gradingScale)
            val slices = letters.map { letter ->
                val count = gradedCourses.count { it.grade.trim().uppercase() == letter }
                GradeSlice(
                    letter = letter,
                    count = count,
                    percentage = if (gradedCourses.isNotEmpty()) count * 100.0 / gradedCourses.size else 0.0,
                    color = colors.getValue(letter)
                )
            }

            drawHeader(state, paints, student)
            drawSummary(
                state = state,
                paints = paints,
                student = student,
                cgpa = cgpa,
                creditsEarned = creditsEarned,
                totalCourses = allCourses.size,
                points = points
            )
            drawChart(state, paints, student, points)
            drawSemesterTable(state, paints, tableRows)
            drawGradeDistribution(state, paints, slices, gradedCourses.size)
            drawGradeCountsTable(state, paints, sortedSemesters, allCourses, letters)
            drawCreditProgress(
                state = state,
                paints = paints,
                cgpa = cgpa,
                creditsEarned = creditsEarned,
                creditsAttempted = creditsAttempted,
                requiredCredits = requiredCredits,
                scale = student.gradingScale,
                targetCgpa = student.targetCgpa
            )
            drawFootnote(state, paints, student.gradingScale)

            state.finish()
            document.writeTo(outputStream)
        } finally {
            document.close()
        }
    }

    // ------------------------------------------------------------------
    // Data
    // ------------------------------------------------------------------

    private fun isGraded(grade: String): Boolean {
        val g = grade.trim().uppercase()
        return g.isNotEmpty() && g != "AWAITING GRADE" && g != "AR"
    }

    private fun buildPoints(completed: List<Semester>, allCourses: List<Course>): List<TermPoint> {
        val result = mutableListOf<TermPoint>()
        val running = mutableListOf<Semester>()
        for (semester in completed) {
            running.add(semester)
            val cgpa = GpaCalcService.calculateCgpa(running, allCourses)
            val termGpa = GpaCalcService.calculateSgpa(
                allCourses.filter { it.semesterId == semester.id },
                semester.gradingScale
            )
            val previous = result.lastOrNull()?.cgpa
            result.add(
                TermPoint(
                    semester = semester,
                    termGpa = termGpa,
                    cgpa = cgpa,
                    change = if (previous == null) null else cgpa - previous
                )
            )
        }
        return result
    }

    private fun buildTableRows(semesters: List<Semester>, allCourses: List<Course>): List<TableRow> {
        val rows = mutableListOf<TableRow>()
        val cgpaBySemester = mutableMapOf<Int, Double>()
        val running = mutableListOf<Semester>()

        for (semester in semesters) {
            val semCourses = allCourses.filter { it.semesterId == semester.id }
            val hasGraded = semCourses.any { isGraded(it.grade) }
            if (hasGraded) running.add(semester)
            cgpaBySemester[semester.id] =
                if (running.isEmpty()) 0.0 else GpaCalcService.calculateCgpa(running, allCourses)

            if (semCourses.isEmpty()) continue
            val cgpa = cgpaBySemester.getValue(semester.id)
            val previous = rows.lastOrNull()?.cgpa
            rows.add(
                TableRow(
                    semester = semester,
                    termGpa = GpaCalcService.calculateSgpa(semCourses, semester.gradingScale),
                    units = semCourses.sumOf { it.units },
                    courses = semCourses.size,
                    cgpa = cgpa,
                    change = if (previous == null) null else cgpa - previous
                )
            )
        }
        return rows
    }

    private fun gradeLetters(scale: Double): List<String> =
        if (scale >= 5.0) listOf("A", "B", "C", "D", "E", "F")
        else listOf("A", "B", "C", "D", "F")

    private fun gradeColors(scale: Double): Map<String, Int> {
        val base = mapOf(
            "A" to Color.parseColor("#2E7D32"),
            "B" to Color.parseColor("#1976D2"),
            "C" to Color.parseColor("#F57C00"),
            "D" to Color.parseColor("#7B1FA2"),
            "F" to Color.parseColor("#D32F2F")
        )
        return if (scale >= 5.0) {
            base + ("E" to Color.parseColor("#0097A7"))
        } else {
            base
        }
    }

    // ------------------------------------------------------------------
    // Sections
    // ------------------------------------------------------------------

    private fun drawHeader(state: PageState, paints: Paints, student: StudentProfile) {
        val centerX = PAGE_WIDTH / 2f
        state.canvas.drawText("ACADEMIC PROGRESS REPORT", centerX, 58f, paints.title)
        state.canvas.drawText(
            "GPA WHIZ  •  STUDENT PERFORMANCE SUMMARY",
            centerX, 74f, paints.subtitle
        )
        state.canvas.drawText("Generated ${formatDateTime(Date())}", centerX, 88f, paints.meta)
        state.canvas.drawLine(MARGIN, 100f, RIGHT_EDGE, 100f, paints.rule)

        var y = 116f
        val leftX = MARGIN
        val rightX = 320f
        val leftMax = rightX - leftX - 16f
        val rightMax = RIGHT_EDGE - rightX

        fun drawRow(leftLabel: String?, leftValue: String?, rightLabel: String?, rightValue: String?) {
            if ((leftValue == null || leftValue.isBlank()) && (rightValue == null || rightValue.isBlank())) return
            if (!leftValue.isNullOrBlank()) {
                drawInfoLine(state.canvas, leftX, y, leftLabel ?: "", leftValue, paints, leftMax)
            }
            if (!rightValue.isNullOrBlank()) {
                drawInfoLine(state.canvas, rightX, y, rightLabel ?: "", rightValue, paints, rightMax)
            }
            y += 15f
        }

        drawRow("STUDENT", student.fullName, "MATRIC NO", student.matricNo)
        drawRow("DEPARTMENT", student.department, "LEVEL", student.currentLevel)
        drawRow(
            "INSTITUTION", student.institution,
            "GRADING SCALE", "${formatScale(student.gradingScale)} scale"
        )

        state.y = y + 6f
    }

    private fun drawInfoLine(
        canvas: Canvas,
        x: Float,
        y: Float,
        label: String,
        value: String,
        paints: Paints,
        maxWidth: Float
    ) {
        val labelText = "$label:"
        canvas.drawText(labelText, x, y, paints.infoLabel)
        val valueX = x + paints.infoLabel.measureText(labelText) + 6f
        val available = maxWidth - (valueX - x)
        canvas.drawText(ellipsize(paints.infoValue, value, available), valueX, y, paints.infoValue)
    }

    private fun drawSummary(
        state: PageState,
        paints: Paints,
        student: StudentProfile,
        cgpa: Double,
        creditsEarned: Int,
        totalCourses: Int,
        points: List<TermPoint>
    ) {
        drawSectionTitle(state, paints, "1.  PERFORMANCE SUMMARY")
        state.ensureSpace(4 * 56f + 3 * 8f + 14f)

        val best = points.maxByOrNull { it.termGpa }
        val lowest = points.minByOrNull { it.termGpa }
        val latest = points.lastOrNull()
        val previousCgpa = if (points.size >= 2) points[points.size - 2].cgpa else null
        val change = latest?.change
        val standing = GpaCalcService.getClassification(cgpa, student.gradingScale)
        val standingColor = Color.parseColor(
            GpaCalcService.getColorForCgpa(cgpa, student.gradingScale)
        )

        data class Tile(
            val label: String,
            val value: String,
            val sub: String,
            val valueColor: Int,
            val valueSize: Float
        )

        val tiles = listOf(
            Tile("CURRENT CGPA", fmt2(cgpa), "Scale: ${formatScale(student.gradingScale)}", BRAND_BLUE, 19f),
            Tile("STANDING", standing, "Class of degree", standingColor, 12f),
            Tile("UNITS EARNED", "$creditsEarned", "of ${student.totalRequiredCredits} required", TEXT_DARK, 19f),
            Tile("TOTAL COURSES", "$totalCourses", "recorded courses", TEXT_DARK, 19f),
            Tile(
                "GOAL CGPA",
                if (student.targetCgpa > 0.0) fmt2(student.targetCgpa) else "Not set",
                "Target to beat",
                student.targetCgpa.takeIf { it > 0.0 }?.let { GOAL_AMBER } ?: TEXT_GREY,
                19f
            ),
            Tile(
                "CHANGE VS PREVIOUS",
                change?.let { signed(it) } ?: "—",
                previousCgpa?.let { "From ${fmt2(it)} CGPA" } ?: "First recorded term",
                when {
                    change == null -> TEXT_GREY
                    change > 0.005 -> UP_GREEN
                    change < -0.005 -> DOWN_RED
                    else -> TEXT_GREY
                },
                19f
            ),
            Tile(
                "BEST TERM GPA",
                best?.let { fmt2(it.termGpa) } ?: "—",
                best?.semester?.name ?: "No completed term",
                UP_GREEN,
                19f
            ),
            Tile(
                "LOWEST TERM GPA",
                lowest?.let { fmt2(it.termGpa) } ?: "—",
                lowest?.semester?.name ?: "No completed term",
                DOWN_RED,
                19f
            )
        )

        val tileWidth = (RIGHT_EDGE - MARGIN - 15f) / 2f
        val tileHeight = 56f
        val gap = 8f
        val startY = state.y

        tiles.forEachIndexed { index, tile ->
            val col = index % 2
            val row = index / 2
            val left = MARGIN + col * (tileWidth + 15f)
            val top = startY + row * (tileHeight + gap)
            val rect = RectF(left, top, left + tileWidth, top + tileHeight)
            state.canvas.drawRoundRect(rect, 9f, 9f, paints.tileFill)
            state.canvas.drawRoundRect(rect, 9f, 9f, paints.tileBorder)

            state.canvas.drawText(tile.label, left + 12f, top + 15f, paints.tileLabel)
            val valuePaint = Paint(paints.tileValue).apply {
                color = tile.valueColor
                textSize = tile.valueSize
            }
            state.canvas.drawText(
                ellipsize(valuePaint, tile.value, tileWidth - 24f),
                left + 12f, top + 36f, valuePaint
            )
            state.canvas.drawText(
                ellipsize(paints.tileSub, tile.sub, tileWidth - 24f),
                left + 12f, top + 49f, paints.tileSub
            )
        }

        state.y = startY + 4 * tileHeight + 3 * gap + 18f
    }

    private fun drawChart(
        state: PageState,
        paints: Paints,
        student: StudentProfile,
        points: List<TermPoint>
    ) {
        drawSectionTitle(state, paints, "2.  CGPA PROGRESSION CURVE")
        state.ensureSpace(268f)

        val canvas = state.canvas
        val plotLeft = MARGIN + 30f
        val plotRight = RIGHT_EDGE - 10f
        val plotTop = state.y + 14f
        val plotBottom = plotTop + 160f
        val plotWidth = plotRight - plotLeft
        val plotHeight = plotBottom - plotTop
        val scale = if (student.gradingScale > 0.0) student.gradingScale else 5.0

        fun yFor(value: Double): Float =
            plotBottom - ((value / scale).coerceIn(0.0, 1.0) * plotHeight).toFloat()

        // Axis labels and light gridlines
        var level = 0
        while (level <= scale.toInt()) {
            val lineY = yFor(level.toDouble())
            canvas.drawLine(plotLeft, lineY, plotRight, lineY, paints.grid)
            canvas.drawText(fmt1(level.toDouble()), plotLeft - 8f, lineY + 3f, paints.axisLabelRight)
            level++
        }

        // Goal line
        var goalY: Float? = null
        if (student.targetCgpa > 0.0 && student.targetCgpa <= scale) {
            val gY = yFor(student.targetCgpa)
            goalY = gY
            canvas.drawLine(plotLeft, gY, plotRight, gY, paints.goalDash)
            canvas.drawText(
                "Goal ${fmt2(student.targetCgpa)}",
                plotRight - 2f, gY - 4f, paints.goalLabel
            )
        }

        if (points.isEmpty()) {
            canvas.drawText(
                "No completed semesters with grades yet.",
                plotLeft, plotTop + plotHeight / 2f, paints.bodyGrey
            )
        } else {
            val xStep = if (points.size > 1) plotWidth / (points.size - 1) else 0f
            val offsets = points.mapIndexed { index, point ->
                val x = if (points.size == 1) plotLeft + plotWidth / 2f else plotLeft + index * xStep
                Pair(x, yFor(point.cgpa))
            }

            // Soft area fill under the curve
            if (offsets.size >= 2) {
                val fillPath = Path().apply {
                    moveTo(offsets.first().first, offsets.first().second)
                    for (i in 1 until offsets.size) {
                        lineTo(offsets[i].first, offsets[i].second)
                    }
                    lineTo(offsets.last().first, plotBottom)
                    lineTo(offsets.first().first, plotBottom)
                    close()
                }
                canvas.drawPath(fillPath, paints.chartArea)
            }

            // Connecting line
            if (offsets.size >= 2) {
                val linePath = Path().apply {
                    moveTo(offsets.first().first, offsets.first().second)
                    for (i in 1 until offsets.size) {
                        lineTo(offsets[i].first, offsets[i].second)
                    }
                }
                canvas.drawPath(linePath, paints.chartLine)
            }

            // Point markers
            offsets.forEach { (x, y) ->
                canvas.drawCircle(x, y, 4.5f, paints.pointFill)
                canvas.drawCircle(x, y, 2.4f, paints.pointCore)
            }

            // Value labels: try four slots and never overlap each other or the goal line.
            val occupied = mutableListOf<RectF>()
            points.forEachIndexed { index, point ->
                val (x, y) = offsets[index]
                val text = fmt2(point.cgpa)
                val textWidth = paints.valueLabel.measureText(text)
                val candidates = listOf(y - 11f, y + 20f, y - 24f, y + 33f)
                var baseline: Float? = null
                for (candidate in candidates) {
                    val rect = RectF(
                        x - textWidth / 2f - 2f,
                        candidate - 8f,
                        x + textWidth / 2f + 2f,
                        candidate + 2f
                    )
                    if (rect.top < plotTop - 6f || rect.bottom > plotBottom + 4f) continue
                    if (goalY != null && rect.top <= goalY + 2f && rect.bottom >= goalY - 10f) continue
                    if (occupied.any { RectF.intersects(it, rect) }) continue
                    baseline = candidate
                    occupied.add(rect)
                    break
                }
                baseline?.let { canvas.drawText(text, x, it, paints.valueLabel) }
            }

            // Semester labels, thinned out when there are many terms.
            val maxLabels = (plotWidth / 42f).toInt().coerceAtLeast(2)
            val step = ((points.size + maxLabels - 1) / maxLabels).coerceAtLeast(1)
            points.forEachIndexed { index, point ->
                if (index % step != 0 && index != points.lastIndex) return@forEachIndexed
                val (x, _) = offsets[index]
                val label = shortSemesterName(point.semester.name, index)
                canvas.drawText(
                    ellipsize(paints.axisLabel, label, 46f),
                    x, plotBottom + 14f, paints.axisLabel
                )
            }
        }

        // Legend
        val legendY = plotBottom + 34f
        var legendX = plotLeft
        canvas.drawLine(legendX, legendY - 3f, legendX + 20f, legendY - 3f, paints.chartLine)
        canvas.drawCircle(legendX + 10f, legendY - 3f, 2.4f, paints.pointCore)
        canvas.drawText("CGPA", legendX + 26f, legendY, paints.legendLabel)
        legendX += 78f
        canvas.drawLine(legendX, legendY - 3f, legendX + 20f, legendY - 3f, paints.goalDash)
        canvas.drawText(
            "Goal CGPA (${fmt2(student.targetCgpa)})",
            legendX + 26f, legendY, paints.legendLabel
        )

        state.y = legendY + 20f
    }

    private fun drawSemesterTable(state: PageState, paints: Paints, rows: List<TableRow>) {
        drawSectionTitle(state, paints, "3.  SEMESTER BREAKDOWN")

        if (rows.isEmpty()) {
            state.ensureSpace(40f)
            state.canvas.drawText(
                "No semester records found. Add semesters and courses to see the breakdown.",
                MARGIN, state.y + 10f, paints.bodyGrey
            )
            state.y += 26f
            return
        }

        drawSemesterTableHeader(state, paints)
        for (row in rows) {
            if (state.ensureSpace(20f)) {
                drawSectionTitle(state, paints, "3.  SEMESTER BREAKDOWN (CONTINUED)")
                drawSemesterTableHeader(state, paints)
            }
            val canvas = state.canvas
            val baseline = state.y + 12f
            canvas.drawText(
                ellipsize(paints.cellText, row.semester.name, 214f),
                MARGIN + 2f, baseline, paints.cellText
            )
            canvas.drawText(fmt2(row.termGpa), 310f, baseline, paints.cellRight)
            canvas.drawText(fmt2(row.cgpa), 356f, baseline, paints.cellRight)
            canvas.drawText("${row.units}", 412f, baseline, paints.cellRight)
            canvas.drawText("${row.courses}", 470f, baseline, paints.cellRight)
            val changeText = row.change?.let { signed(it) } ?: "—"
            canvas.drawText(changeText, RIGHT_EDGE - 2f, baseline, paints.cellRight)
            state.y += 18f
            canvas.drawLine(MARGIN, state.y, RIGHT_EDGE, state.y, paints.rowRule)
        }
        state.y += 16f
    }

    private fun drawSemesterTableHeader(state: PageState, paints: Paints) {
        val canvas = state.canvas
        canvas.drawRect(MARGIN, state.y, RIGHT_EDGE, state.y + 18f, paints.tableHeaderFill)
        val baseline = state.y + 12f
        canvas.drawText("SEMESTER", MARGIN + 2f, baseline, paints.tableHeader)
        canvas.drawText("TERM GPA", 310f, baseline, paints.tableHeaderRight)
        canvas.drawText("CGPA", 356f, baseline, paints.tableHeaderRight)
        canvas.drawText("UNITS", 412f, baseline, paints.tableHeaderRight)
        canvas.drawText("COURSES", 470f, baseline, paints.tableHeaderRight)
        canvas.drawText("CHANGE", RIGHT_EDGE - 2f, baseline, paints.tableHeaderRight)
        state.y += 18f
        canvas.drawLine(MARGIN, state.y, RIGHT_EDGE, state.y, paints.rule)
    }

    private fun drawGradeDistribution(
        state: PageState,
        paints: Paints,
        slices: List<GradeSlice>,
        totalGraded: Int
    ) {
        drawSectionTitle(state, paints, "4.  GRADE DISTRIBUTION")
        state.ensureSpace(196f)

        val canvas = state.canvas
        val top = state.y + 4f

        if (totalGraded == 0) {
            canvas.drawRoundRect(
                RectF(MARGIN, top, RIGHT_EDGE, top + 56f), 8f, 8f, paints.tileFill
            )
            canvas.drawText(
                "No graded courses recorded yet, so there is no distribution to plot.",
                MARGIN + 14f, top + 32f, paints.bodyGrey
            )
            state.y = top + 70f
            return
        }

        val centerX = MARGIN + 72f
        val centerY = top + 74f
        val radius = 58f
        val ringRect = RectF(centerX - radius, centerY - radius, centerX + radius, centerY + radius)

        canvas.drawArc(ringRect, 0f, 360f, false, paints.donutTrack)

        var startAngle = -90f
        val active = slices.filter { it.count > 0 }
        if (active.size == 1) {
            canvas.drawArc(ringRect, -90f, 360f, false, paints.donutArc(active.first().color))
        } else {
            active.forEach { slice ->
                val sweep = (slice.percentage / 100.0 * 360.0).toFloat()
                if (sweep > 0f) {
                    canvas.drawArc(ringRect, startAngle, sweep, false, paints.donutArc(slice.color))
                    startAngle += sweep
                }
            }
        }

        canvas.drawText("$totalGraded", centerX, centerY + 2f, paints.donutTotal)
        canvas.drawText(if (totalGraded == 1) "Course" else "Courses", centerX, centerY + 14f, paints.donutCaption)

        val legendLeft = MARGIN + 160f
        var legendY = top + 12f
        slices.forEach { slice ->
            canvas.drawCircle(legendLeft + 4f, legendY - 3f, 4f, paints.legendDot(slice.color))
            canvas.drawText("Grade ${slice.letter}", legendLeft + 14f, legendY, paints.legendGrade)
            canvas.drawText(
                "${slice.count}  (${"%.0f".format(Locale.US, slice.percentage)}%)",
                legendLeft + 68f, legendY, paints.legendValue
            )
            legendY += 16f
        }

        val insight = insightLine(slices, totalGraded)
        val insightY = top + 156f
        canvas.drawRoundRect(
            RectF(MARGIN, insightY - 14f, RIGHT_EDGE, insightY + 8f), 6f, 6f, paints.insightFill
        )
        canvas.drawText(ellipsize(paints.insightText, insight, RIGHT_EDGE - MARGIN - 24f), MARGIN + 12f, insightY, paints.insightText)

        state.y = insightY + 24f
    }

    private fun insightLine(slices: List<GradeSlice>, totalGraded: Int): String {
        if (totalGraded == 0) return "No graded courses recorded yet."
        val nonZero = slices.filter { it.count > 0 }
        if (nonZero.size == 1) {
            return "All of your grades are ${nonZero.first().letter}'s (100%)"
        }
        val top = slices.maxByOrNull { it.count }
        return if (top != null && top.count > 0) {
            "Most of your grades are ${top.letter}'s (${"%.0f".format(Locale.US, top.percentage)}%)"
        } else {
            "Grades evenly distributed."
        }
    }

    private fun drawGradeCountsTable(
        state: PageState,
        paints: Paints,
        semesters: List<Semester>,
        allCourses: List<Course>,
        letters: List<String>
    ) {
        drawSectionTitle(state, paints, "5.  GRADE COUNTS PER SEMESTER")
        state.ensureSpace(60f)

        val relevant = semesters.filter { sem -> allCourses.any { it.semesterId == sem.id } }
        if (relevant.isEmpty()) {
            state.canvas.drawText("No semester grade records found.", MARGIN, state.y + 10f, paints.bodyGrey)
            state.y += 26f
            return
        }

        drawGradeCountsHeader(state, paints, letters)
        val columnRight = RIGHT_EDGE - 4f
        val columnStep = 32f
        for (semester in relevant) {
            if (state.ensureSpace(20f)) {
                drawSectionTitle(state, paints, "5.  GRADE COUNTS PER SEMESTER (CONTINUED)")
                drawGradeCountsHeader(state, paints, letters)
            }
            val canvas = state.canvas
            val baseline = state.y + 12f
            val nameMax = (columnRight - (letters.size - 1) * columnStep) - (MARGIN + 2f) - 50f
            canvas.drawText(
                ellipsize(paints.cellText, semester.name, nameMax),
                MARGIN + 2f, baseline, paints.cellText
            )
            val semGraded = allCourses.filter { it.semesterId == semester.id && isGraded(it.grade) }
            letters.forEachIndexed { index, letter ->
                val x = columnRight - (letters.size - 1 - index) * columnStep
                val count = semGraded.count { it.grade.trim().uppercase() == letter }
                canvas.drawText("$count", x, baseline, paints.cellRight)
            }
            state.y += 18f
            canvas.drawLine(MARGIN, state.y, RIGHT_EDGE, state.y, paints.rowRule)
        }
        state.y += 16f
    }

    private fun drawGradeCountsHeader(state: PageState, paints: Paints, letters: List<String>) {
        val canvas = state.canvas
        canvas.drawRect(MARGIN, state.y, RIGHT_EDGE, state.y + 18f, paints.tableHeaderFill)
        val baseline = state.y + 12f
        canvas.drawText("SEMESTER", MARGIN + 2f, baseline, paints.tableHeader)
        val columnRight = RIGHT_EDGE - 4f
        val columnStep = 32f
        letters.forEachIndexed { index, letter ->
            val x = columnRight - (letters.size - 1 - index) * columnStep
            canvas.drawText(letter, x, baseline, paints.tableHeaderRight)
        }
        state.y += 18f
        canvas.drawLine(MARGIN, state.y, RIGHT_EDGE, state.y, paints.rule)
    }

    private fun drawCreditProgress(
        state: PageState,
        paints: Paints,
        cgpa: Double,
        creditsEarned: Int,
        creditsAttempted: Int,
        requiredCredits: Int,
        scale: Double,
        targetCgpa: Double
    ) {
        drawSectionTitle(state, paints, "6.  CREDIT PROGRESS")
        state.ensureSpace(120f)

        val canvas = state.canvas
        val progress = if (requiredCredits > 0) {
            (creditsEarned.toDouble() / requiredCredits).coerceIn(0.0, 1.0)
        } else {
            0.0
        }

        canvas.drawText(
            "$creditsEarned / $requiredCredits credit units earned",
            MARGIN, state.y + 10f, paints.progressValue
        )

        val barTop = state.y + 20f
        val barRect = RectF(MARGIN, barTop, RIGHT_EDGE, barTop + 12f)
        canvas.drawRoundRect(barRect, 6f, 6f, paints.progressTrack)
        if (progress > 0.0) {
            val filled = RectF(MARGIN, barTop, MARGIN + (RIGHT_EDGE - MARGIN) * progress.toFloat(), barTop + 12f)
            canvas.drawRoundRect(filled, 6f, 6f, paints.progressFill)
        }

        val remaining = (requiredCredits - creditsAttempted).coerceAtLeast(0)
        canvas.drawText(
            "${(progress * 100).toInt()}% complete  •  $remaining units remaining",
            MARGIN, barTop + 28f, paints.bodyGrey
        )

        var nextY = barTop + 44f
        if (targetCgpa > 0.0 && requiredCredits > 0 && creditsAttempted < requiredCredits) {
            val remainingUnits = requiredCredits - creditsAttempted
            val needed = (targetCgpa * requiredCredits - cgpa * creditsAttempted) / remainingUnits
            val text = when {
                needed <= 0.0 ->
                    "You have already met your ${fmt2(targetCgpa)} CGPA goal with your earned units."
                needed > scale ->
                    "Average term GPA needed over the remaining $remainingUnits units to reach ${fmt2(targetCgpa)}: ${fmt2(needed)} (above the ${formatScale(scale)} scale maximum)"
                else ->
                    "Average term GPA needed over the remaining $remainingUnits units to reach ${fmt2(targetCgpa)}: ${fmt2(needed)}"
            }
            state.y = nextY - 8f
            drawWrappedParagraph(state, paints, text, paints.goalNote)
            nextY = state.y + 12f
        }

        state.y = nextY + 4f
    }

    private fun drawFootnote(state: PageState, paints: Paints, scale: Double) {
        drawSectionTitle(state, paints, "7.  NOTES")
        val points = if (scale >= 5.0) "A=5, B=4, C=3, D=2, E=1, F=0" else "A=4, B=3, C=2, D=1, F=0"
        drawWrappedParagraph(
            state,
            paints,
            "CGPA is the credit-unit-weighted average of grade points across all graded courses, so a course " +
                "with more units has more influence on the result. Grade points on the " +
                "${formatScale(scale)} scale are: $points. Courses still awaiting a grade are excluded from CGPA, " +
                "term GPA and earned units. The semester table lists every recorded course, while the grade " +
                "distribution and grade-count tables include only courses with a final letter grade."
        )
    }

    // ------------------------------------------------------------------
    // Drawing helpers
    // ------------------------------------------------------------------

    private fun drawSectionTitle(state: PageState, paints: Paints, title: String) {
        state.ensureSpace(46f)
        state.canvas.drawText(title, MARGIN, state.y + 10f, paints.sectionTitle)
        state.canvas.drawLine(MARGIN, state.y + 16f, RIGHT_EDGE, state.y + 16f, paints.rule)
        state.y += 28f
    }

    private fun drawWrappedParagraph(state: PageState, paints: Paints, text: String, paint: Paint = paints.bodyGrey) {
        val maxWidth = RIGHT_EDGE - MARGIN
        val words = text.split(" ")
        var line = ""
        for (word in words) {
            val attempt = if (line.isEmpty()) word else "$line $word"
            if (paint.measureText(attempt) <= maxWidth) {
                line = attempt
            } else {
                state.ensureSpace(13f)
                state.canvas.drawText(line, MARGIN, state.y + 8f, paint)
                state.y += 12f
                line = word
            }
        }
        if (line.isNotEmpty()) {
            state.ensureSpace(13f)
            state.canvas.drawText(line, MARGIN, state.y + 8f, paint)
            state.y += 12f
        }
    }

    private fun ellipsize(paint: Paint, text: String, maxWidth: Float): String {
        if (maxWidth <= 0f || paint.measureText(text) <= maxWidth) return text
        val suffix = "..."
        var end = text.length
        while (end > 0 && paint.measureText(text.substring(0, end) + suffix) > maxWidth) {
            end--
        }
        return if (end <= 0) suffix else text.substring(0, end).trimEnd() + suffix
    }

    private fun shortSemesterName(name: String, index: Int): String {
        val trimmed = name.trim()
        return if (trimmed.length <= 10) trimmed else "S${index + 1}"
    }

    private fun formatDateTime(date: Date): String =
        SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).format(date)

    private fun formatScale(scale: Double): String =
        if (scale == scale.toInt().toDouble()) "%.1f".format(Locale.US, scale) else "%.2f".format(Locale.US, scale)

    private fun fmt1(value: Double): String = "%.1f".format(Locale.US, value)

    private fun fmt2(value: Double): String = "%.2f".format(Locale.US, value)

    private fun signed(value: Double): String = when {
        value > 0.005 -> "▲ +${fmt2(value)}"
        value < -0.005 -> "▼ ${fmt2(value)}"
        else -> "0.00"
    }

    // ------------------------------------------------------------------
    // Paints and pagination
    // ------------------------------------------------------------------

    private class Paints {
        private val bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        private val regular = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)

        private fun text(size: Float, color: Int, tf: Typeface? = regular, align: Paint.Align = Paint.Align.LEFT) =
            Paint().apply {
                isAntiAlias = true
                textSize = size
                this.color = color
                typeface = tf
                textAlign = align
            }

        val title = text(20f, BRAND_BLUE, bold, Paint.Align.CENTER)
        val subtitle = text(8f, TEXT_GREY, bold, Paint.Align.CENTER).apply { letterSpacing = 0.05f }
        val meta = text(8.5f, TEXT_GREY, regular, Paint.Align.CENTER)
        val sectionTitle = text(11f, BRAND_BLUE, bold)
        val rule = Paint().apply { color = BORDER_LIGHT; strokeWidth = 1f }
        val rowRule = Paint().apply { color = Color.parseColor("#F1F5F9"); strokeWidth = 0.7f }

        val infoLabel = text(7f, BRAND_BLUE, bold).apply { letterSpacing = 0.02f }
        val infoValue = text(9.5f, TEXT_DARK, bold)

        val tileFill = Paint().apply { color = PANEL_LIGHT; style = Paint.Style.FILL }
        val tileBorder = Paint().apply {
            color = BORDER_LIGHT
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        }
        val tileLabel = text(6.8f, TEXT_GREY, bold).apply { letterSpacing = 0.04f }
        val tileValue = text(19f, TEXT_DARK, bold)
        val tileSub = text(7f, TEXT_GREY)

        val grid = Paint().apply { color = GRID_LIGHT; strokeWidth = 0.8f }
        val axisLabel = text(7f, TEXT_GREY, regular, Paint.Align.CENTER)
        val axisLabelRight = text(7f, TEXT_GREY, regular, Paint.Align.RIGHT)
        val goalDash = Paint().apply {
            color = GOAL_AMBER
            strokeWidth = 1.4f
            style = Paint.Style.STROKE
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(7f, 5f), 0f)
        }
        val goalLabel = text(7f, GOAL_AMBER, bold, Paint.Align.RIGHT)
        val chartArea = Paint().apply { color = CHART_FILL; style = Paint.Style.FILL }
        val chartLine = Paint().apply {
            color = BRAND_BLUE
            strokeWidth = 2.4f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val pointFill = Paint().apply { color = Color.WHITE; style = Paint.Style.FILL }
        val pointCore = Paint().apply { color = BRAND_BLUE; style = Paint.Style.FILL }
        val valueLabel = text(7.5f, BRAND_BLUE, bold, Paint.Align.CENTER)
        val legendLabel = text(7.5f, TEXT_GREY, bold)

        val tableHeaderFill = Paint().apply { color = PANEL_LIGHT; style = Paint.Style.FILL }
        val tableHeader = text(6.8f, TEXT_GREY, bold)
        val tableHeaderRight = text(6.8f, TEXT_GREY, bold, Paint.Align.RIGHT)
        val cellText = text(8.5f, TEXT_DARK)
        val cellRight = text(8.5f, TEXT_DARK, regular, Paint.Align.RIGHT)
        val bodyGrey = text(8.5f, TEXT_GREY)

        val donutTrack = Paint().apply {
            color = Color.parseColor("#EDF1F7")
            style = Paint.Style.STROKE
            strokeWidth = 24f
        }
        fun donutArc(color: Int) = Paint().apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 24f
            strokeCap = Paint.Cap.BUTT
        }
        val donutTotal = text(19f, TEXT_DARK, bold, Paint.Align.CENTER)
        val donutCaption = text(6.8f, TEXT_GREY, bold, Paint.Align.CENTER)

        fun legendDot(color: Int) = Paint().apply {
            this.color = color
            style = Paint.Style.FILL
        }
        val legendGrade = text(7.8f, TEXT_DARK, bold)
        val legendValue = text(7.8f, TEXT_GREY)

        val insightFill = Paint().apply { color = Color.parseColor("#F1F5F9"); style = Paint.Style.FILL }
        val insightText = text(8f, TEXT_DARK, bold)

        val progressValue = text(10f, TEXT_DARK, bold)
        val progressTrack = Paint().apply { color = Color.parseColor("#E8EDF3"); style = Paint.Style.FILL }
        val progressFill = Paint().apply { color = BRAND_BLUE; style = Paint.Style.FILL }
        val goalNote = text(8f, GOAL_AMBER, bold)
    }

    private class PageState(
        private val document: PdfDocument,
        private val reportHeader: String
    ) {
        var pageNumber = 0
            private set
        private var page: PdfDocument.Page? = null
        lateinit var canvas: Canvas
            private set
        var y = 0f

        private val footerRule = Paint().apply { color = BORDER_LIGHT; strokeWidth = 0.8f }
        private val footerText = Paint().apply {
            isAntiAlias = true
            color = TEXT_GREY
            textSize = 7.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        private val footerRight = Paint(footerText).apply { textAlign = Paint.Align.RIGHT }
        private val continuationTitle = Paint().apply {
            isAntiAlias = true
            color = TEXT_GREY
            textSize = 8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val continuationName = Paint(continuationTitle).apply { textAlign = Paint.Align.RIGHT }

        fun begin() {
            newPage(continued = false)
            y = 44f
        }

        fun ensureSpace(needed: Float): Boolean {
            if (y + needed <= CONTENT_BOTTOM) return false
            newPage(continued = true)
            return true
        }

        private fun newPage(continued: Boolean) {
            page?.let { document.finishPage(it) }
            pageNumber += 1
            val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            val newPage = document.startPage(info)
            page = newPage
            canvas = newPage.canvas

            if (continued) {
                canvas.drawText("ACADEMIC PROGRESS REPORT", MARGIN, 40f, continuationTitle)
                canvas.drawText(reportHeader, RIGHT_EDGE, 40f, continuationName)
                canvas.drawLine(MARGIN, 47f, RIGHT_EDGE, 47f, footerRule)
                y = 62f
            }

            // Footer on every page
            canvas.drawLine(MARGIN, 792f, RIGHT_EDGE, 792f, footerRule)
            canvas.drawText("Generated by GPA Whiz", MARGIN, 806f, footerText)
            canvas.drawText("Page $pageNumber", RIGHT_EDGE, 806f, footerRight)
        }

        fun finish() {
            page?.let { document.finishPage(it) }
            page = null
        }
    }
}
