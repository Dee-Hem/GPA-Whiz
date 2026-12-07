package com.deehem.gpawhiz.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.room.withTransaction
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.deehem.gpawhiz.data.*
import com.deehem.gpawhiz.service.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream

class GpaViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getDatabase(application)
    val gpaDao = db.gpaDao()
    val scholarshipDao = db.scholarshipDao()

    // Flowing States
    val studentProfile: StateFlow<StudentProfile> = gpaDao.getStudentProfile()
        .map { it ?: StudentProfile() }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = StudentProfile()
        )

    val semesters: StateFlow<List<Semester>> = gpaDao.getAllSemesters()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val academicPeriods: StateFlow<List<AcademicPeriod>> = gpaDao.getAllAcademicPeriods()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val courses: StateFlow<List<Course>> = gpaDao.getAllCourses()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val timetableSlots: StateFlow<List<TimetableSlot>> = gpaDao.getAllTimetableSlots()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Outstanding Carry-over courses flow
    val carryOverCourses: StateFlow<List<Course>> = gpaDao.getAllCourses()
        .combine(gpaDao.getStudentProfile()) { allCourses, profile ->
            val scale = profile?.gradingScale ?: 5.0
            allCourses.filter { it.grade.uppercase() == "F" || it.isCarryOver }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // SCHOLARSHIP FLOWS
    val scholarships: StateFlow<List<Scholarship>> = scholarshipDao.getAllScholarships()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val scholarshipRequirements: StateFlow<List<ScholarshipRequirement>> = scholarshipDao.getAllRequirements()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val scholarshipTimelineEvents: StateFlow<List<ScholarshipTimelineEvent>> = scholarshipDao.getAllTimelineEvents()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val scholarshipReminders: StateFlow<List<ScholarshipReminder>> = scholarshipDao.getAllReminders()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val essayDrafts: StateFlow<List<EssayDraft>> = scholarshipDao.getAllDrafts()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val studySessions: StateFlow<List<StudySession>> = gpaDao.getAllStudySessions()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val exams: StateFlow<List<Exam>> = gpaDao.getAllExams()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // CURRENCY & EXCHANGE RATES STATE
    private val currencyPrefs = application.getSharedPreferences("gpa_whiz_currency_prefs", Context.MODE_PRIVATE)
    
    // Theme Preference (0 = System, 1 = Light, 2 = Dark)
    private val _themeMode = MutableStateFlow(currencyPrefs.getInt("theme_mode", 0))
    val themeMode: StateFlow<Int> = _themeMode.asStateFlow()

    fun setThemeMode(mode: Int) {
        currencyPrefs.edit().putInt("theme_mode", mode).apply()
        _themeMode.value = mode
    }

    // Biometric / App Lock Preference
    private val _biometricEnabled = MutableStateFlow(currencyPrefs.getBoolean("biometric_lock_enabled", false))
    val biometricEnabled: StateFlow<Boolean> = _biometricEnabled.asStateFlow()

    fun setBiometricEnabled(enabled: Boolean) {
        currencyPrefs.edit().putBoolean("biometric_lock_enabled", enabled).apply()
        _biometricEnabled.value = enabled
        _uiMessage.value = if (enabled) "Biometric App Lock enabled" else "Biometric App Lock disabled"
    }

    private val _defaultCurrency = MutableStateFlow(
        currencyPrefs.getString("base_currency", "NGN")?.let { CurrencyConverter.normalizeCurrencyCode(it) } ?: "NGN"
    )
    val defaultCurrency: StateFlow<String> = _defaultCurrency.asStateFlow()

    val exchangeRates: StateFlow<List<ExchangeRate>> = scholarshipDao.getAllExchangeRates()
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun setDefaultCurrency(currency: String) {
        val clean = CurrencyConverter.normalizeCurrencyCode(currency)
        currencyPrefs.edit().putString("base_currency", clean).apply()
        _defaultCurrency.value = clean
        _uiMessage.value = "Default currency set to $clean (${CurrencyConverter.getCurrencyName(clean)})"
    }

    fun saveExchangeRate(from: String, to: String, rate: Double, source: String = "") {
        val fromClean = CurrencyConverter.normalizeCurrencyCode(from)
        val toClean = CurrencyConverter.normalizeCurrencyCode(to)
        if (fromClean == toClean) {
            _uiMessage.value = "From and To currencies cannot be the same ($fromClean)."
            return
        }
        if (rate <= 0.0) {
            _uiMessage.value = "Invalid rate. Exchange rate must be greater than zero."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val entry = ExchangeRate(
                fromCurrency = fromClean,
                toCurrency = toClean,
                rate = rate,
                sourceDescription = source.trim(),
                lastUpdated = System.currentTimeMillis()
            )
            scholarshipDao.insertExchangeRate(entry)
            _uiMessage.value = "Saved exchange rate: 1 $fromClean = ${CurrencyConverter.formatRateValue(rate)} $toClean"
        }
    }

    fun deleteExchangeRate(rate: ExchangeRate) {
        viewModelScope.launch(Dispatchers.IO) {
            scholarshipDao.deleteExchangeRate(rate)
            _uiMessage.value = "Deleted exchange rate ${rate.fromCurrency} → ${rate.toCurrency}."
        }
    }

    // UI Status Helpers
    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage = _uiMessage.asStateFlow()

    fun clearUiMessage() {
        _uiMessage.value = null
    }

    // STUDENT PROFILE CRUD
    fun updateProfile(
        name: String,
        institution: String,
        matric: String,
        faculty: String,
        dept: String,
        level: String,
        session: String,
        semesterId: Int,
        gradYear: String,
        scale: Double,
        targetCgpa: Double,
        totalRequiredCredits: Int
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = StudentProfile(
                id = 1,
                fullName = name,
                institution = institution,
                matricNo = matric,
                faculty = faculty,
                department = dept,
                currentLevel = level,
                academicSession = session,
                currentSemesterId = semesterId,
                graduationYear = gradYear,
                gradingScale = scale,
                targetCgpa = targetCgpa,
                totalRequiredCredits = totalRequiredCredits
            )
            gpaDao.insertStudentProfile(updated)
            _uiMessage.value = "Student profile saved."
        }
    }

    // SEMESTERS CRUD
    fun addSemester(name: String, scale: Double) {
        viewModelScope.launch(Dispatchers.IO) {
            val semSize = semesters.value.size
            val mSemester = Semester(name = name, gradingScale = scale, rank = semSize)
            gpaDao.insertSemester(mSemester)
            _uiMessage.value = "Semester added successfully."
        }
    }

    fun deleteSemester(semester: Semester) {
        viewModelScope.launch(Dispatchers.IO) {
            gpaDao.deleteCoursesForSemester(semester.id)
            gpaDao.deleteSemester(semester)
            _uiMessage.value = "Semester and its courses deleted."
        }
    }

    fun saveAcademicCalendar(semester: Semester, startDate: Long?, periods: List<AcademicPeriod>) {
        viewModelScope.launch(Dispatchers.IO) {
            val ordered = periods.mapIndexed { index, period ->
                period.copy(semesterId = semester.id, sortOrder = index)
            }
            if (AcademicCalendarLayout.validationError(ordered, startDate) != null) {
                _uiMessage.value = AcademicCalendarLayout.validationError(ordered, startDate)
                return@launch
            }
            db.withTransaction {
                gpaDao.updateSemester(semester.copy(timelineStartDate = startDate))
                gpaDao.deleteAcademicPeriodsForSemester(semester.id)
                if (ordered.isNotEmpty()) gpaDao.insertAcademicPeriods(ordered)
            }
            _uiMessage.value = "Academic calendar saved."
        }
    }

    // COURSES CRUD
    fun addCourse(
        semesterId: Int,
        code: String,
        title: String,
        units: Int,
        score: Int,
        grade: String,
        isCarryOver: Boolean,
        assessmentBreakdown: String? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val course = Course(
                semesterId = semesterId,
                code = code.uppercase(),
                title = title,
                units = units,
                score = score,
                grade = grade,
                isCarryOver = isCarryOver || grade.uppercase() == "F",
                assessmentBreakdown = assessmentBreakdown
            )
            gpaDao.insertCourse(course)
            _uiMessage.value = "Course ${code.uppercase()} added."
        }
    }

    fun updateCourse(
        courseId: Int,
        semesterId: Int,
        code: String,
        title: String,
        units: Int,
        score: Int,
        grade: String,
        isCarryOver: Boolean,
        assessmentBreakdown: String? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = Course(
                id = courseId,
                semesterId = semesterId,
                code = code.uppercase(),
                title = title,
                units = units,
                score = score,
                grade = grade,
                isCarryOver = isCarryOver || grade.uppercase() == "F",
                assessmentBreakdown = assessmentBreakdown
            )
            gpaDao.insertCourse(updated)
            _uiMessage.value = "Course updated."
        }
    }

    fun deleteCourse(course: Course) {
        viewModelScope.launch(Dispatchers.IO) {
            gpaDao.deleteCourse(course)
            _uiMessage.value = "Course deleted."
        }
    }

    // TIMETABLE CRUD
    fun addTimetableSlot(
        context: Context,
        courseId: Int?,
        courseCode: String,
        venue: String,
        dayOfWeek: Int,
        startTime: String,
        endTime: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val slot = TimetableSlot(
                courseId = courseId,
                courseCode = courseCode.uppercase(),
                venue = venue,
                dayOfWeek = dayOfWeek,
                startTime = startTime,
                endTime = endTime,
                alertEnabled = true
            )
            val newId = gpaDao.insertTimetableSlot(slot)
            val savedSlot = slot.copy(id = newId.toInt())
            
            launch(Dispatchers.Main) {
                AlarmScheduler.scheduleAlarm(context, savedSlot)
            }
            _uiMessage.value = "Lecture schedule saved."
        }
    }

    fun deleteTimetableSlot(context: Context, slot: TimetableSlot) {
        viewModelScope.launch(Dispatchers.IO) {
            launch(Dispatchers.Main) {
                AlarmScheduler.cancelAlarm(context, slot)
            }
            gpaDao.deleteTimetableSlot(slot)
            _uiMessage.value = "Lecture schedule cleared."
        }
    }

    fun toggleAlertForSlot(context: Context, slot: TimetableSlot) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = slot.copy(alertEnabled = !slot.alertEnabled)
            gpaDao.updateTimetableSlot(updated)
            
            launch(Dispatchers.Main) {
                if (updated.alertEnabled) {
                    AlarmScheduler.scheduleAlarm(context, updated)
                } else {
                    AlarmScheduler.cancelAlarm(context, updated)
                }
            }
        }
    }

    // SCHOLARSHIPS CRUD
    fun addScholarship(
        name: String,
        organization: String,
        description: String,
        amount: Double,
        currency: String,
        applicationUrl: String,
        organizationWebsite: String,
        contactEmail: String,
        notes: String,
        openingDate: Long?,
        deadlineDate: Long?,
        expectedFeedbackDate: Long?,
        testDate: Long?,
        interviewDate: Long?,
        followUpDate: Long?,
        status: String,
        minCgpa: Double?,
        minScale: Double = 5.0,
        initialRequirements: List<PredefinedRequirement> = emptyList()
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val scholarship = Scholarship(
                name = name.trim(),
                organization = organization.trim(),
                description = description.trim(),
                amount = amount,
                currency = currency.ifBlank { "₦" },
                applicationUrl = applicationUrl.trim(),
                organizationWebsite = organizationWebsite.trim(),
                contactEmail = contactEmail.trim(),
                notes = notes.trim(),
                openingDate = openingDate,
                deadlineDate = deadlineDate,
                expectedFeedbackDate = expectedFeedbackDate,
                testDate = testDate,
                interviewDate = interviewDate,
                followUpDate = followUpDate,
                status = status,
                minCgpa = minCgpa,
                minScale = minScale,
                dateAdded = System.currentTimeMillis()
            )
            val newId = scholarshipDao.insertScholarship(scholarship).toInt()

            // Auto-create initial timeline event
            scholarshipDao.insertTimelineEvent(
                ScholarshipTimelineEvent(
                    scholarshipId = newId,
                    date = System.currentTimeMillis(),
                    title = "Scholarship Added",
                    description = "Initial record drafted with status: $status",
                    isAutomatic = true
                )
            )

            // Add any selected initial requirements
            for (req in initialRequirements) {
                scholarshipDao.insertRequirement(
                    ScholarshipRequirement(
                        scholarshipId = newId,
                        title = req.title,
                        category = req.category,
                        status = RequirementStatus.NOT_STARTED,
                        details = req.defaultDetails
                    )
                )
            }

            _uiMessage.value = "Scholarship '${name.trim()}' saved."
        }
    }

    fun updateScholarship(scholarship: Scholarship) {
        viewModelScope.launch(Dispatchers.IO) {
            scholarshipDao.updateScholarship(scholarship)
            _uiMessage.value = "Scholarship details updated."
        }
    }

    fun updateScholarshipStatus(scholarship: Scholarship, newStatus: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (scholarship.status != newStatus) {
                val updated = scholarship.copy(
                    status = newStatus,
                    dateApplied = if (newStatus == ScholarshipStatus.SUBMITTED && scholarship.dateApplied == null) System.currentTimeMillis() else scholarship.dateApplied
                )
                scholarshipDao.updateScholarship(updated)
                scholarshipDao.insertTimelineEvent(
                    ScholarshipTimelineEvent(
                        scholarshipId = scholarship.id,
                        date = System.currentTimeMillis(),
                        title = "Status Changed",
                        description = "Status updated from '${scholarship.status}' to '$newStatus'",
                        isAutomatic = true
                    )
                )
                _uiMessage.value = "Status updated to '$newStatus'."
            }
        }
    }

    fun recordScholarshipOutcome(
        scholarship: Scholarship,
        outcome: String,
        awardAmount: Double?,
        awardCurrency: String?,
        awardDate: Long?,
        awardNotes: String?
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val finalStatus = when (outcome.lowercase()) {
                "awarded" -> ScholarshipStatus.AWARDED
                "rejected" -> ScholarshipStatus.REJECTED
                "withdrawn" -> ScholarshipStatus.WITHDRAWN
                else -> scholarship.status
            }
            val updated = scholarship.copy(
                status = finalStatus,
                outcome = outcome,
                awardAmount = awardAmount,
                awardCurrency = awardCurrency ?: scholarship.currency,
                awardDate = awardDate ?: System.currentTimeMillis(),
                awardNotes = awardNotes
            )
            scholarshipDao.updateScholarship(updated)
            scholarshipDao.insertTimelineEvent(
                ScholarshipTimelineEvent(
                    scholarshipId = scholarship.id,
                    date = awardDate ?: System.currentTimeMillis(),
                    title = "Outcome Recorded: $outcome",
                    description = if (outcome.equals("Awarded", ignoreCase = true) && awardAmount != null) {
                        "Awarded funding of ${awardCurrency ?: scholarship.currency}%,.0f. ${awardNotes ?: ""}".trim()
                    } else {
                        awardNotes ?: "Outcome recorded as $outcome"
                    },
                    isAutomatic = true
                )
            )
            _uiMessage.value = "Outcome '$outcome' recorded."
        }
    }

    fun deleteScholarship(scholarship: Scholarship) {
        viewModelScope.launch(Dispatchers.IO) {
            scholarshipDao.deleteRequirementsForScholarship(scholarship.id)
            scholarshipDao.deleteTimelineEventsForScholarship(scholarship.id)
            scholarshipDao.deleteRemindersForScholarship(scholarship.id)
            scholarshipDao.deleteScholarship(scholarship)
            _uiMessage.value = "Scholarship removed."
        }
    }

    // REQUIREMENTS CRUD
    fun addRequirement(
        scholarshipId: Int,
        title: String,
        category: String,
        details: String = "",
        deadline: Long? = null,
        notes: String = ""
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val req = ScholarshipRequirement(
                scholarshipId = scholarshipId,
                title = title.trim(),
                category = category,
                status = RequirementStatus.NOT_STARTED,
                details = details.trim(),
                deadline = deadline,
                notes = notes.trim()
            )
            scholarshipDao.insertRequirement(req)
            scholarshipDao.insertTimelineEvent(
                ScholarshipTimelineEvent(
                    scholarshipId = scholarshipId,
                    date = System.currentTimeMillis(),
                    title = "Requirement Added",
                    description = "Added requirement '${title.trim()}' ($category)",
                    isAutomatic = true
                )
            )
            _uiMessage.value = "Requirement '${title.trim()}' added."
        }
    }

    fun updateRequirement(requirement: ScholarshipRequirement) {
        viewModelScope.launch(Dispatchers.IO) {
            scholarshipDao.updateRequirement(requirement)
            _uiMessage.value = "Requirement updated."
        }
    }

    fun toggleRequirementStatus(requirement: ScholarshipRequirement) {
        viewModelScope.launch(Dispatchers.IO) {
            val nextStatus = when (requirement.status) {
                RequirementStatus.NOT_STARTED -> RequirementStatus.IN_PROGRESS
                RequirementStatus.IN_PROGRESS -> RequirementStatus.COMPLETED
                RequirementStatus.COMPLETED -> RequirementStatus.NOT_STARTED
                RequirementStatus.SUBMITTED -> RequirementStatus.COMPLETED
                else -> RequirementStatus.NOT_STARTED
            }
            val updated = requirement.copy(status = nextStatus)
            scholarshipDao.updateRequirement(updated)
            if (nextStatus == RequirementStatus.COMPLETED) {
                scholarshipDao.insertTimelineEvent(
                    ScholarshipTimelineEvent(
                        scholarshipId = requirement.scholarshipId,
                        date = System.currentTimeMillis(),
                        title = "Requirement Completed",
                        description = "Completed requirement '${requirement.title}'",
                        isAutomatic = true
                    )
                )
            }
            _uiMessage.value = "${requirement.title}: $nextStatus"
        }
    }

    fun deleteRequirement(requirement: ScholarshipRequirement) {
        viewModelScope.launch(Dispatchers.IO) {
            scholarshipDao.deleteRequirement(requirement)
            _uiMessage.value = "Requirement removed."
        }
    }

    // TIMELINE EVENTS CRUD
    fun addManualTimelineEvent(scholarshipId: Int, title: String, description: String, date: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val event = ScholarshipTimelineEvent(
                scholarshipId = scholarshipId,
                date = date,
                title = title.trim(),
                description = description.trim(),
                isAutomatic = false
            )
            scholarshipDao.insertTimelineEvent(event)
            _uiMessage.value = "Timeline note recorded."
        }
    }

    fun deleteTimelineEvent(event: ScholarshipTimelineEvent) {
        viewModelScope.launch(Dispatchers.IO) {
            scholarshipDao.deleteTimelineEvent(event)
            _uiMessage.value = "Timeline entry removed."
        }
    }

    // REMINDERS
    fun addScholarshipReminder(
        scholarshipId: Int,
        eventType: String,
        reminderTime: Long,
        offsetDays: Int,
        notes: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val reminder = ScholarshipReminder(
                scholarshipId = scholarshipId,
                eventType = eventType,
                reminderTime = reminderTime,
                offsetDays = offsetDays,
                isEnabled = true,
                notes = notes
            )
            scholarshipDao.insertReminder(reminder)
            _uiMessage.value = "Reminder scheduled."
        }
    }

    fun toggleScholarshipReminder(reminder: ScholarshipReminder) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = reminder.copy(isEnabled = !reminder.isEnabled)
            scholarshipDao.updateReminder(updated)
        }
    }

    fun deleteScholarshipReminder(reminder: ScholarshipReminder) {
        viewModelScope.launch(Dispatchers.IO) {
            scholarshipDao.deleteReminder(reminder)
            _uiMessage.value = "Reminder removed."
        }
    }

    // PDF EXPORTS
    fun exportTranscriptPdf(outputStream: OutputStream) {
        try {
            OfficialTranscriptPdfGenerator.generateTranscriptPdf(
                student = studentProfile.value,
                semesters = semesters.value,
                allCourses = courses.value,
                outputStream = outputStream
            )
            _uiMessage.value = "Transcript PDF compiled successfully."
        } catch (e: Exception) {
            _uiMessage.value = "PDF Export failed: ${e.message}"
        }
    }

    /**
     * Builds the combined progress report PDF on a background thread. The stream is
     * always closed and the result is reported back on the main thread.
     */
    fun exportProgressReportPdf(
        outputStream: OutputStream,
        onComplete: (success: Boolean, message: String) -> Unit = { _, _ -> }
    ) {
        val student = studentProfile.value
        val semesterList = semesters.value
        val courseList = courses.value
        viewModelScope.launch(Dispatchers.IO) {
            var success = false
            var message = "Progress report export failed."
            try {
                ProgressReportPdfGenerator.generate(
                    student = student,
                    semesters = semesterList,
                    allCourses = courseList,
                    outputStream = outputStream
                )
                success = true
                message = "Progress report saved as PDF."
            } catch (e: Exception) {
                message = "Progress report export failed: ${e.message}"
            } finally {
                try {
                    outputStream.close()
                } catch (_: Exception) {
                }
            }
            withContext(Dispatchers.Main) {
                _uiMessage.value = message
                onComplete(success, message)
            }
        }
    }

    fun exportLectureTimetablePdf(
        outputStream: OutputStream,
        layout: LectureTimetablePdfLayout,
        semesterId: Int?
    ) {
        try {
            val allCourses = courses.value
            val courseById = allCourses.associateBy { it.id }
            val selectedSemester = semesterId?.let { id -> semesters.value.find { it.id == id } }
                ?: semesters.value.find { it.id == studentProfile.value.currentSemesterId }
            val exportSlots = timetableSlots.value.filter { slot ->
                val linkedCourse = slot.courseId?.let(courseById::get)
                semesterId == null || linkedCourse == null || linkedCourse.semesterId == semesterId
            }
            val semesterOrSession = selectedSemester?.name
                ?: studentProfile.value.academicSession.ifBlank { "Academic Session" }

            LectureTimetablePdfGenerator.generate(
                student = studentProfile.value,
                semesterOrSession = semesterOrSession,
                slots = exportSlots,
                courses = allCourses,
                layout = layout,
                outputStream = outputStream
            )
            _uiMessage.value = "Lecture timetable PDF exported."
        } catch (e: Exception) {
            _uiMessage.value = "Lecture timetable PDF export failed: ${e.message}"
        }
    }

    fun exportExamTimetablePdf(outputStream: OutputStream, upcomingOnly: Boolean) {
        try {
            ExamTimetablePdfGenerator.generate(
                student = studentProfile.value,
                exams = exams.value,
                courses = courses.value,
                upcomingOnly = upcomingOnly,
                outputStream = outputStream
            )
            _uiMessage.value = "Exam timetable PDF exported."
        } catch (e: Exception) {
            _uiMessage.value = "Exam timetable PDF export failed: ${e.message}"
        }
    }

    fun exportScholarshipsPdf(outputStream: OutputStream, activeOnly: Boolean = false) {
        try {
            val list = if (activeOnly) {
                scholarships.value.filter { it.status in ScholarshipStatus.ACTIVE }
            } else {
                scholarships.value
            }
            val cgpa = GpaCalcService.calculateCgpa(semesters.value, courses.value)
            ScholarshipPdfGenerator.generateScholarshipReportPdf(
                student = studentProfile.value,
                calculatedCgpa = cgpa,
                scholarships = list,
                allRequirements = scholarshipRequirements.value,
                outputStream = outputStream,
                reportTitle = if (activeOnly) "ACTIVE SCHOLARSHIP APPLICATIONS REPORT" else "COMPLETE SCHOLARSHIP TRACKER REPORT",
                defaultCurrency = defaultCurrency.value,
                exchangeRates = exchangeRates.value
            )
            _uiMessage.value = "Scholarship PDF report generated."
        } catch (e: Exception) {
            _uiMessage.value = "Scholarship PDF Export failed: ${e.message}"
        }
    }

    fun exportSingleScholarshipPdf(scholarship: Scholarship, outputStream: OutputStream) {
        try {
            val reqs = scholarshipRequirements.value.filter { it.scholarshipId == scholarship.id }
            val events = scholarshipTimelineEvents.value.filter { it.scholarshipId == scholarship.id }
            val cgpa = GpaCalcService.calculateCgpa(semesters.value, courses.value)
            ScholarshipPdfGenerator.generateSingleScholarshipDossierPdf(
                student = studentProfile.value,
                calculatedCgpa = cgpa,
                scholarship = scholarship,
                requirements = reqs,
                timelineEvents = events,
                outputStream = outputStream,
                defaultCurrency = defaultCurrency.value,
                exchangeRates = exchangeRates.value
            )
            _uiMessage.value = "Dossier PDF exported."
        } catch (e: Exception) {
            _uiMessage.value = "Dossier PDF Export failed: ${e.message}"
        }
    }

    fun exportScholarshipsXlsx(outputStream: OutputStream) {
        try {
            val cgpa = GpaCalcService.calculateCgpa(semesters.value, courses.value)
            ScholarshipXlsxGenerator.generateScholarshipWorkbook(
                student = studentProfile.value,
                calculatedCgpa = cgpa,
                scholarships = scholarships.value,
                allRequirements = scholarshipRequirements.value,
                allTimelineEvents = scholarshipTimelineEvents.value,
                outputStream = outputStream,
                defaultCurrency = defaultCurrency.value,
                exchangeRates = exchangeRates.value
            )
            _uiMessage.value = "Scholarship Excel workbook (.xlsx) exported."
        } catch (e: Exception) {
            _uiMessage.value = "Excel Export failed: ${e.message}"
        }
    }

    fun exportSingleScholarshipXlsx(scholarship: Scholarship, outputStream: OutputStream) {
        try {
            val reqs = scholarshipRequirements.value.filter { it.scholarshipId == scholarship.id }
            val events = scholarshipTimelineEvents.value.filter { it.scholarshipId == scholarship.id }
            val cgpa = GpaCalcService.calculateCgpa(semesters.value, courses.value)
            ScholarshipXlsxGenerator.generateSingleScholarshipWorkbook(
                student = studentProfile.value,
                calculatedCgpa = cgpa,
                scholarship = scholarship,
                requirements = reqs,
                timelineEvents = events,
                outputStream = outputStream,
                defaultCurrency = defaultCurrency.value,
                exchangeRates = exchangeRates.value
            )
            _uiMessage.value = "Scholarship Excel (.xlsx) exported."
        } catch (e: Exception) {
            _uiMessage.value = "Excel Export failed: ${e.message}"
        }
    }

    // DATA PORTABILITY EXPORT
    fun exportBackup(): String {
        return BackupRestoreHelper.exportToJson(
            profile = studentProfile.value,
            semesters = semesters.value,
            courses = courses.value,
            timetable = timetableSlots.value,
            exams = exams.value,
            scholarships = scholarships.value,
            requirements = scholarshipRequirements.value,
            timelineEvents = scholarshipTimelineEvents.value,
            reminders = scholarshipReminders.value,
            drafts = essayDrafts.value,
            studySessions = studySessions.value,
            academicPeriods = academicPeriods.value
        )
    }

    // DATA PORTABILITY IMPORT
    fun restoreBackup(context: Context, jsonString: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val data = BackupRestoreHelper.parseBackupJson(jsonString)
                
                // Nuclear reset tables
                gpaDao.getStudySessionsDirect().forEach {
                    AlarmScheduler.cancelLegacyStudyAlarm(context, it.id)
                    AlarmScheduler.cancelStudyAlarm(context, it)
                }
                gpaDao.clearAllStudySessions()
                gpaDao.clearAllAcademicPeriods()
                gpaDao.clearAllSemesters()
                if (data.exams != null) {
                    gpaDao.clearAllExams()
                }
                gpaDao.clearAllCourses()
                gpaDao.clearAllTimetableSlots()
                scholarshipDao.clearAllScholarships()
                scholarshipDao.clearAllRequirements()
                scholarshipDao.clearAllTimelineEvents()
                scholarshipDao.clearAllReminders()
                scholarshipDao.clearAllDrafts()

                // Insert elements
                gpaDao.insertStudentProfile(data.profile)
                for (sem in data.semesters) {
                    gpaDao.insertSemester(sem)
                }
                if (data.academicPeriods.isNotEmpty()) {
                    gpaDao.insertAcademicPeriods(data.academicPeriods)
                }
                for (course in data.courses) {
                    gpaDao.insertCourse(course)
                }
                for (slot in data.timetable) {
                    gpaDao.insertTimetableSlot(slot)
                }
                data.exams?.forEach { exam ->
                    gpaDao.insertExam(exam)
                }
                gpaDao.insertStudySessions(data.studySessions)

                // Insert scholarships & related entities
                for (s in data.scholarships) {
                    scholarshipDao.insertScholarship(s)
                }
                for (req in data.requirements) {
                    scholarshipDao.insertRequirement(req)
                }
                for (t in data.timelineEvents) {
                    scholarshipDao.insertTimelineEvent(t)
                }
                for (r in data.reminders) {
                    scholarshipDao.insertReminder(r)
                }
                for (d in data.drafts) {
                    scholarshipDao.insertDraft(d)
                }

                AlarmScheduler.rescheduleAll(context, data.timetable)
                AlarmScheduler.rescheduleStudySessionAlarms(context, data.studySessions)
                _uiMessage.value = "Database backup restored successfully."
            } catch (e: Exception) {
                _uiMessage.value = "Validation Failed: Corrupted schema! ${e.message}"
            }
        }
    }

    // ESSAY & SOP DRAFTS CRUD
    fun addDraft(
        title: String,
        body: String = "",
        scholarshipId: Int? = null,
        wordLimit: Int? = null,
        onCreated: ((EssayDraft) -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val draft = EssayDraft(
                title = title.ifBlank { "Untitled Draft" },
                body = body,
                scholarshipId = scholarshipId,
                wordLimit = wordLimit,
                lastModified = System.currentTimeMillis()
            )
            val id = scholarshipDao.insertDraft(draft)
            _uiMessage.value = "Draft created."
            onCreated?.let { it(draft.copy(id = id.toInt())) }
        }
    }

    fun updateDraft(draft: EssayDraft) {
        viewModelScope.launch(Dispatchers.IO) {
            scholarshipDao.updateDraft(draft.copy(lastModified = System.currentTimeMillis()))
        }
    }

    fun deleteDraft(draft: EssayDraft) {
        viewModelScope.launch(Dispatchers.IO) {
            scholarshipDao.deleteDraft(draft)
            _uiMessage.value = "Draft deleted."
        }
    }

    // STUDY SESSIONS CRUD
    fun addStudySession(
        courseId: Int,
        courseCode: String,
        date: Long,
        startTime: String,
        durationMinutes: Int,
        recurrence: String = StudyRecurrence.NONE,
        repeatWeeks: Int = 12,
        untilDate: Long? = null,
        reminderEnabled: Boolean = true
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (recurrence != StudyRecurrence.NONE && recurrence != StudyRecurrence.WEEKLY) {
                _uiMessage.value = "Select a valid repeat option."
                return@launch
            }
            if (recurrence == StudyRecurrence.WEEKLY &&
                (untilDate?.let { it < date } == true || (untilDate == null && repeatWeeks !in 2..52))
            ) {
                _uiMessage.value = "Choose 2 to 52 weeks or a valid end date."
                return@launch
            }
            val seriesId = if (recurrence == StudyRecurrence.WEEKLY) {
                java.util.UUID.randomUUID().toString()
            } else null
            val dates = if (seriesId != null) {
                generateWeeklyOccurrenceDates(
                    firstDateMillis = date,
                    weeks = if (untilDate == null) repeatWeeks else null,
                    untilDateMillis = untilDate
                )
            } else listOf(date)
            if (recurrence == StudyRecurrence.WEEKLY && dates.size !in 2..52) {
                _uiMessage.value = "A weekly series must include between 2 and 52 occurrences."
                return@launch
            }
            val sessions = dates.map { occurrenceDate ->
                StudySession(
                    courseId = courseId,
                    courseCode = courseCode,
                    date = occurrenceDate,
                    startTime = startTime,
                    durationMinutes = durationMinutes,
                    reminderEnabled = reminderEnabled,
                    seriesId = seriesId,
                    recurrence = recurrence
                )
            }
            val ids = db.withTransaction { gpaDao.insertStudySessions(sessions) }
            val insertedSessions = sessions.zip(ids).map { (session, id) -> session.copy(id = id.toInt()) }
            AlarmScheduler.rescheduleStudySessionAlarms(getApplication(), insertedSessions)
            _uiMessage.value = "Study session for $courseCode scheduled."
        }
    }

    fun updateStudySessionStatus(session: StudySession, status: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = session.copy(status = status)
            gpaDao.updateStudySession(updated)
            refreshStudySessionAlarms(updated)
        }
    }

    fun updateStudySession(session: StudySession) {
        viewModelScope.launch(Dispatchers.IO) {
            gpaDao.updateStudySession(session)
            refreshStudySessionAlarms(session)
            _uiMessage.value = "Study session updated."
        }
    }

    fun editStudySession(
        session: StudySession,
        scope: StudySeriesScope,
        recurrence: String,
        repeatWeeks: Int,
        untilDate: Long?
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (recurrence != StudyRecurrence.NONE && recurrence != StudyRecurrence.WEEKLY) {
                _uiMessage.value = "Select a valid repeat option."
                return@launch
            }
            if (recurrence == StudyRecurrence.WEEKLY &&
                (untilDate?.let { it < session.date } == true || (untilDate == null && repeatWeeks !in 1..52))
            ) {
                _uiMessage.value = "Choose a valid weekly repeat length or end date."
                return@launch
            }
            val edited = session.copy(recurrence = recurrence, isRecurring = false, dayOfWeek = null)
            if (session.seriesId == null && recurrence == StudyRecurrence.WEEKLY) {
                val dates = generateWeeklyOccurrenceDates(
                    session.date,
                    weeks = if (untilDate == null) repeatWeeks else null,
                    untilDateMillis = untilDate
                )
                if (dates.size !in 2..52) {
                    _uiMessage.value = "A weekly series must include between 2 and 52 occurrences."
                    return@launch
                }
                val seriesId = java.util.UUID.randomUUID().toString()
                val seriesSessions = dates.mapIndexed { index, date ->
                    edited.copy(
                        id = if (index == 0) session.id else 0,
                        date = date,
                        status = if (index == 0) session.status else StudyStatus.UPCOMING,
                        seriesId = seriesId,
                        recurrence = StudyRecurrence.WEEKLY
                    )
                }
                val newRows = seriesSessions.drop(1)
                db.withTransaction {
                    gpaDao.updateStudySession(seriesSessions.first())
                    if (newRows.isNotEmpty()) gpaDao.insertStudySessions(newRows)
                }
                refreshStudySessionAlarms(seriesSessions.first())
                _uiMessage.value = "Study session updated."
                return@launch
            }

            val previousSeriesId = session.seriesId
            val existing = getStudySessionGroup(session)
            val plannedDates = if (recurrence == StudyRecurrence.WEEKLY && scope != StudySeriesScope.THIS_ONLY) {
                generateWeeklyOccurrenceDates(
                    session.date,
                    weeks = if (untilDate == null) repeatWeeks else null,
                    untilDateMillis = untilDate
                )
            } else null
            if (plannedDates != null && plannedDates.isEmpty()) {
                _uiMessage.value = "The repeat end date must include at least one occurrence."
                return@launch
            }
            val plan = planStudySeriesEdit(existing, edited, scope, plannedDates)
            db.withTransaction {
                if (plan.updatedSessions.isNotEmpty()) gpaDao.updateStudySessions(plan.updatedSessions)
                if (plan.deletedSessions.isNotEmpty()) gpaDao.deleteStudySessions(plan.deletedSessions)
                if (plan.insertedSessions.isNotEmpty()) gpaDao.insertStudySessions(plan.insertedSessions)
            }
            existing.forEach { oldSession ->
                AlarmScheduler.cancelLegacyStudyAlarm(getApplication(), oldSession.id)
                AlarmScheduler.cancelStudyAlarm(getApplication(), oldSession)
            }
            plan.deletedSessions.forEach { AlarmScheduler.cancelStudyAlarm(getApplication(), it) }
            if (previousSeriesId != null && recurrence == StudyRecurrence.NONE) {
                val remainingPreviousSeries = gpaDao.getStudySessionsBySeriesId(previousSeriesId)
                AlarmScheduler.rescheduleStudySessionAlarms(getApplication(), remainingPreviousSeries)
            }
            if (recurrence == StudyRecurrence.NONE) {
                AlarmScheduler.rescheduleStudySessionAlarms(getApplication(), plan.updatedSessions)
            } else {
                val latestEditedSession = gpaDao.getStudySessionById(session.id) ?: plan.updatedSessions.firstOrNull()
                if (latestEditedSession != null) refreshStudySessionAlarms(latestEditedSession)
            }
            _uiMessage.value = "Study session updated."
        }
    }

    fun toggleStudySessionAlert(session: StudySession) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = session.copy(reminderEnabled = !session.reminderEnabled)
            gpaDao.updateStudySession(updated)
            refreshStudySessionAlarms(updated)
        }
    }

    fun deleteStudySession(session: StudySession, scope: StudySeriesScope = StudySeriesScope.THIS_ONLY) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = getStudySessionGroup(session)
            val deleted = sessionsToDeleteForScope(existing, session, scope)
            db.withTransaction { gpaDao.deleteStudySessions(deleted) }
            deleted.forEach {
                AlarmScheduler.cancelLegacyStudyAlarm(getApplication(), it.id)
                AlarmScheduler.cancelStudyAlarm(getApplication(), it)
            }
            refreshStudySessionAlarms(session, existing - deleted.toSet())
            _uiMessage.value = "Study session removed."
        }
    }

    private suspend fun getStudySessionGroup(session: StudySession): List<StudySession> =
        if (session.seriesId != null) {
            gpaDao.getStudySessionsBySeriesId(session.seriesId)
        } else {
            listOfNotNull(gpaDao.getStudySessionById(session.id))
        }

    private suspend fun refreshStudySessionAlarms(
        session: StudySession,
        sessions: List<StudySession>? = null
    ) {
        AlarmScheduler.rescheduleStudySessionAlarms(getApplication(), sessions ?: getStudySessionGroup(session))
    }

    // EXAMS CRUD
    fun addExam(
        courseId: Int,
        courseCode: String,
        date: Long,
        time: String,
        endTime: String?,
        venue: String,
        seatNumber: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val exam = Exam(
                courseId = courseId,
                courseCode = courseCode,
                date = date,
                time = time,
                alertEnabled = true,
                endTime = endTime,
                venue = venue,
                seatNumber = seatNumber
            )
            val id = gpaDao.insertExam(exam)
            launch(Dispatchers.Main) {
                AlarmScheduler.scheduleExamAlarm(getApplication(), exam.copy(id = id.toInt()))
            }
            _uiMessage.value = "Exam for $courseCode added."
        }
    }

    fun updateExamDetails(exam: Exam, endTime: String?, venue: String, seatNumber: String) {
        viewModelScope.launch(Dispatchers.IO) {
            gpaDao.updateExam(exam.copy(endTime = endTime, venue = venue, seatNumber = seatNumber))
            _uiMessage.value = "Exam details updated."
        }
    }

    fun deleteExam(exam: Exam) {
        viewModelScope.launch(Dispatchers.IO) {
            launch(Dispatchers.Main) {
                AlarmScheduler.cancelExamAlarm(getApplication(), exam)
            }
            gpaDao.deleteExam(exam)
            _uiMessage.value = "Exam record removed."
        }
    }

    fun toggleExamAlert(exam: Exam) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = exam.copy(alertEnabled = !exam.alertEnabled)
            gpaDao.updateExam(updated)
            launch(Dispatchers.Main) {
                if (updated.alertEnabled) {
                    AlarmScheduler.scheduleExamAlarm(getApplication(), updated)
                } else {
                    AlarmScheduler.cancelExamAlarm(getApplication(), updated)
                }
            }
        }
    }

    fun exportExamToCalendar(exam: Exam) {
        viewModelScope.launch(Dispatchers.Main) {
            AlarmScheduler.exportExamToCalendar(getApplication(), exam)
        }
    }
}
