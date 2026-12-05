/*
 *  This file is part of AndroidIDE.
 *
 *  AndroidIDE is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  AndroidIDE is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *   along with AndroidIDE.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.itsaky.androidide.dialogs

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

/**
 * Holds the latest AI session Log and Result in memory so EditorActivityKt can display
 * them in the collapsible left split-panel while the project builds on the right.
 */
object AiSessionLogStore {

    private val _appName = MutableLiveData("")
    val appName: LiveData<String> = _appName

    private val _modelName = MutableLiveData("")
    val modelName: LiveData<String> = _modelName

    private val _logText = MutableLiveData("")
    val logText: LiveData<String> = _logText

    private val _conclusionText = MutableLiveData("")
    val conclusionText: LiveData<String> = _conclusionText

    private val _hasActiveAiSession = MutableLiveData(false)
    val hasActiveAiSession: LiveData<Boolean> = _hasActiveAiSession

    fun startSession(app: String, model: String) {
        _appName.postValue(app)
        _modelName.postValue(model)
        _logText.postValue("")
        _conclusionText.postValue("")
        _hasActiveAiSession.postValue(true)
    }

    fun updateLog(fullLog: String) {
        _logText.postValue(fullLog)
        if (fullLog.isNotBlank()) {
            _hasActiveAiSession.postValue(true)
        }
    }

    fun updateConclusion(conclusion: String?) {
        _conclusionText.postValue(conclusion.orEmpty())
        if (!conclusion.isNullOrBlank()) {
            _hasActiveAiSession.postValue(true)
        }
    }
}