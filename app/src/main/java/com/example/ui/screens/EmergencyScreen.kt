package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.room.EmergencyInfoEntity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WarmSafetyScreen(
    emergencyInfo: EmergencyInfoEntity?,
    onSaveEmergency: (String, String, String, String) -> Unit
) {
    var contacts by remember(emergencyInfo) { mutableStateOf(emergencyInfo?.contactsJson ?: "") }
    var medicalNotes by remember(emergencyInfo) { mutableStateOf(emergencyInfo?.medicalNotes ?: "") }
    var meetingPoint by remember(emergencyInfo) { mutableStateOf(emergencyInfo?.meetingPoint ?: "") }
    var instructions by remember(emergencyInfo) { mutableStateOf(emergencyInfo?.safetyInstructions ?: "") }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Safety & SOS", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Saved on this phone",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "Write your real emergency details below so they stay readable even with no signal or internet.",
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            OutlinedTextField(
                value = contacts,
                onValueChange = { contacts = it },
                label = { Text("Emergency contacts & numbers") },
                placeholder = { Text("e.g. Local emergency number, Mom's number, neighbor") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("emergency_contacts_input"),
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = medicalNotes,
                onValueChange = { medicalNotes = it },
                label = { Text("Medical & assistance notes") },
                placeholder = { Text("e.g. Blood type, allergies, daily medicines") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("emergency_medical_input"),
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = meetingPoint,
                onValueChange = { meetingPoint = it },
                label = { Text("Emergency meeting place") },
                placeholder = { Text("e.g. School gate or neighborhood park") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("emergency_meeting_point_input"),
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = instructions,
                onValueChange = { instructions = it },
                label = { Text("Family safety instructions") },
                placeholder = { Text("e.g. Grab water, flashlight, and meet at the gate") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("emergency_instructions_input"),
                minLines = 3,
                maxLines = 5,
                shape = RoundedCornerShape(12.dp)
            )

            Button(
                onClick = { onSaveEmergency(contacts, medicalNotes, meetingPoint, instructions) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("save_emergency_info_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Save emergency info", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
