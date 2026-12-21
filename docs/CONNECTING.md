# Connecting a facility's EMR to MyChart Ethiopia

For hospital and clinic IT teams, and EMR vendors.

A facility that already has an EMR keeps it as the official record. The EMR sends MyChart a copy of each
patient's record, and MyChart shows it to the patient and to the patient's MyChart doctors, next to what other
facilities have sent. Entries from your EMR are **read-only** in MyChart: to change one, change it in your EMR
and send it again.

## 1. Getting connected

A MyChart platform administrator:

1. adds your facility (**Facilities → Add a facility**) and sets it to **Uses its own EMR**
2. chooses whether final lab results are shown to patients as soon as they arrive, or only after a doctor
   releases each one in MyChart
3. creates a **connection key** for your EMR and gives it to you over a secure channel. It starts with `mcfk_`
   and is shown once. Store it like a password. A key can be revoked at any time, and you can have more than one
   (for example, one per server) to change keys without downtime
4. adds the facility's doctors who also use MyChart, so your EMR can name them

## 2. Sending records

```
POST https://<mychart-domain>/fhir/r4
Authorization: Bearer mcfk_…
Content-Type: application/fhir+json

{ "resourceType": "Bundle", "type": "transaction", "entry": [ … ] }
```

- FHIR **R4**, JSON only. `GET /fhir/r4/metadata` returns the CapabilityStatement and needs no key.
- Send a **Bundle** of type `transaction` (all entries or none) or `batch` (each entry on its own; the response
  says which failed). At most 500 entries per bundle.
- Each resource needs its **`id` in your EMR**. Sending a resource again with the same id updates it; nothing is
  duplicated. Ids are scoped to your facility, so they never clash with another facility's.
- References may use `ResourceType/id` (your id) or the `fullUrl` of another entry in the same bundle. Send a
  Patient before, or in the same bundle as, anything that refers to it.
- The response is a `transaction-response` or `batch-response` Bundle. Each entry has `201 Created` or `200 OK`,
  and a `location` with the MyChart id. Errors come back as an `OperationOutcome` with a plain-English message.
- Wrong or revoked key: `401`. Malformed bundle or an entry MyChart cannot accept: `400` (`409` for an identifier
  that belongs to another patient).

## 3. What MyChart reads

Only the fields below are used; anything else is accepted and ignored.

| Resource | Fields used |
|---|---|
| **Patient** | `id`; `identifier` (Fayda number with system `urn:et:fayda`; any other system, such as your MRN, is kept as your facility's identifier); `name` (`use: official` preferred; `given`, `family`); `birthDate`; `telecom` phone; `generalPractitioner` |
| **Practitioner** | `id`; `name`; `telecom` email |
| **Condition** | `subject`; `code` (`text`, or a coding `display`; ICD-10 from system `http://hl7.org/fhir/sid/icd-10`); `clinicalStatus`; `verificationStatus` (`entered-in-error`); `onsetDateTime` or `onsetPeriod.start`; `recorder` |
| **AllergyIntolerance** | `patient`; `code.text`; `clinicalStatus`; `verificationStatus`; `criticality`; `reaction[0].severity` and `manifestation[0].text`; `recorder` |
| **MedicationRequest** | `subject`; `medicationCodeableConcept.text` (or `medicationReference.display`); `status`; `authoredOn`; `requester`; `dosageInstruction[0]` (`text` or `patientInstruction`, and `doseAndRate[0].doseQuantity`); `dispenseRequest.numberOfRepeatsAllowed` (refills, up to 12) |
| **Encounter** | `subject`; `status`; `type[0]` or `class.display`; `period.start` |
| **Appointment** | `status`; `start`; `end`; `participant[].actor` (the Patient, and a Practitioner) |
| **DiagnosticReport** | `subject`; `code.text`; `status`; `effectiveDateTime`; `resultsInterpreter` or `performer`; `conclusion` (shown as the doctor's note); `result` (each an Observation: in the bundle, or `contained` as `#id`) |
| **Observation** (inside a report only) | `code.text`; `valueQuantity`, `valueString` or `valueCodeableConcept`; `referenceRange[0].low/high`; `interpretation` (`A`, `AA`, `HH`, `LL`, `POS`, `DET` and `R` mark a value abnormal; high and low are worked out from the range) |

Times without a zone are read as Addis Ababa time.

## 4. Patients

MyChart keeps **one record per person** across facilities. A Patient you send is matched, in order, by:

1. the `id` your EMR gave it before
2. any of your facility's identifiers (such as your MRN)
3. their Fayda number

If none match, a new MyChart record is created. MyChart never overwrites a shared patient's name or date of
birth from one facility; it only fills in a missing Fayda number or phone number.

## 5. Doctors

When a resource names a Practitioner whose email belongs to a MyChart doctor added to your facility, that doctor
gets access to the patient in MyChart. The first such doctor becomes the patient's primary MyChart doctor, who can
invite the patient to the portal. Other clinicians are shown by the name your EMR sends.

## 6. Lab results

Results are released to the patient as your facility chose: straight away when they are final, or after a MyChart
doctor with access to the patient reviews and releases them. Preliminary results are never shown to patients.

## 7. Example

```json
{
  "resourceType": "Bundle",
  "type": "transaction",
  "entry": [
    { "resource": { "resourceType": "Patient", "id": "1001",
        "identifier": [ { "system": "urn:et:fayda", "value": "123456789012" },
                        { "system": "https://hospital.example.et/mrn", "value": "MRN-1001" } ],
        "name": [ { "use": "official", "family": "Bekele", "given": [ "Abebe" ] } ],
        "birthDate": "1984-03-12",
        "telecom": [ { "system": "phone", "value": "0911223344" } ] } },
    { "resource": { "resourceType": "Practitioner", "id": "dr-hana",
        "name": [ { "text": "Dr. Hana Tesfaye" } ],
        "telecom": [ { "system": "email", "value": "hana@hospital.example.et" } ] } },
    { "resource": { "resourceType": "Condition", "id": "cond-77",
        "subject": { "reference": "Patient/1001" },
        "code": { "text": "Essential hypertension",
                  "coding": [ { "system": "http://hl7.org/fhir/sid/icd-10", "code": "I10" } ] },
        "clinicalStatus": { "coding": [ { "code": "active" } ] },
        "recorder": { "reference": "Practitioner/dr-hana" } } },
    { "resource": { "resourceType": "DiagnosticReport", "id": "lab-555", "status": "final",
        "subject": { "reference": "Patient/1001" }, "code": { "text": "Lipid panel" },
        "effectiveDateTime": "2026-12-20T09:00:00+03:00",
        "contained": [ { "resourceType": "Observation", "id": "tc", "code": { "text": "Total cholesterol" },
                         "valueQuantity": { "value": 212, "unit": "mg/dL" },
                         "referenceRange": [ { "high": { "value": 200 } } ] } ],
        "result": [ { "reference": "#tc" } ] } }
  ]
}
```

Try it against a developer machine with `curl`:

```bash
curl -s http://127.0.0.1:8080/fhir/r4 -H "Authorization: Bearer $KEY" \
  -H "Content-Type: application/fhir+json" --data @bundle.json
```

## Coming next

- **Back to your EMR:** appointment requests, refill requests and patient messages, as FHIR resources your EMR
  collects.
- **Patient activation codes** printed on your after-visit summary, so patients can join MyChart without an email
  invitation.
