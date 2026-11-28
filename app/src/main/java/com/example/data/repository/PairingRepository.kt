package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.model.PairDocument
import com.example.data.model.UserRole
import com.example.data.remote.OperationType
import com.example.data.remote.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlin.random.Random

/*
 * ReachCall Firestore Security Rules (mirrored in /firestore.rules):
 *
 * rules_version = '2';
 * service cloud.firestore {
 *   match /databases/{database}/documents {
 *     match /{document=**} { allow read, write: if false; }
 *
 *     // /pairs/{pairCode}
 *     // - Only paired parent and child can read their pair's data (and signed-in users can
 *     //   get an unclaimed/new 6-digit code doc during creation or atomic claim).
 *     // - Anyone claiming a pairing must do so only while childUserId == ''.
 *     // - /stops/{stopId}: Child can create/update/delete stops; parent and child can read.
 *     // - /events/{eventId}: Child can ONLY create unhandled events (handled == false),
 *     //   never update or delete them. Parent can ONLY update the handled field (false -> true).
 *   }
 * }
 */

class PairingRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in before accessing Firestore.")
    }

    suspend fun generateAndCreatePair(): Result<String> {
        var currentPath = "pairs"
        return try {
            val uid = requireUserId()
            repeat(8) {
                val candidateCode = Random.nextInt(100_000, 1_000_000).toString()
                val docRef = db.collection("pairs").document(candidateCode)
                currentPath = docRef.path
                val existing = docRef.get().await()
                if (!existing.exists()) {
                    val payload = mapOf(
                        "parentUserId" to uid,
                        "childUserId" to "",
                        "childName" to "",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                    docRef.set(payload).await()
                    return Result.success(candidateCode)
                }
            }
            Result.failure(IllegalStateException("Could not allocate a unique 6-digit pairing code. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, currentPath)
            Result.failure(e)
        }
    }

    fun observePair(pairCode: String): Flow<PairDocument?> = flow {
        val uid = requireUserId()
        require(PAIR_CODE_REGEX.matches(pairCode)) { "Pairing code must be 6 digits." }
        val docRef = db.collection("pairs").document(pairCode)
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        null
                    } else {
                        snapshot.toObject(
                            PairDocument::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, docRef.path)
                    }
                    throw error
                }
        )
    }

    suspend fun findExistingPairForUser(role: UserRole): Result<PairDocument?> {
        val path = "pairs"
        return try {
            val uid = requireUserId()
            val filterField = when (role) {
                UserRole.PARENT -> "parentUserId"
                UserRole.CHILD -> "childUserId"
                UserRole.UNSELECTED -> return Result.success(null)
            }
            val querySnapshot = db.collection(path)
                .whereEqualTo(filterField, uid)
                .get()
                .await()
            val pair = querySnapshot.documents
                .mapNotNull {
                    it.toObject(
                        PairDocument::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .maxByOrNull { it.createdAt?.seconds ?: 0L }
            Result.success(pair)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun claimPair(pairCode: String, childName: String): Result<PairDocument> {
        val trimmedCode = pairCode.trim()
        val trimmedName = childName.trim()
        var docPath = "pairs/$trimmedCode"
        return try {
            val uid = requireUserId()
            require(PAIR_CODE_REGEX.matches(trimmedCode)) {
                "Enter a valid 6-digit pairing code."
            }
            require(trimmedName.length in 1..40) {
                "Enter your name (1 to 40 characters)."
            }

            val docRef = db.collection("pairs").document(trimmedCode)
            docPath = docRef.path

            val claimedPair = db.runTransaction { transaction ->
                val snapshot = transaction.get(docRef)
                if (!snapshot.exists()) {
                    throw PairClaimException("No pairing found for code $trimmedCode. Check the code on the parent's phone.")
                }
                val existingChildUid = snapshot.getString("childUserId").orEmpty()
                if (existingChildUid.isNotEmpty()) {
                    throw PairClaimException("This code has already been claimed. Ask the parent to generate a new code.")
                }
                val parentUid = snapshot.getString("parentUserId").orEmpty()
                transaction.update(
                    docRef,
                    mapOf(
                        "childUserId" to uid,
                        "childName" to trimmedName,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                PairDocument(
                    id = trimmedCode,
                    parentUserId = parentUid,
                    childUserId = uid,
                    childName = trimmedName,
                    createdAt = snapshot.getTimestamp("createdAt"),
                    updatedAt = null,
                )
            }.await()

            Result.success(claimedPair)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PairClaimException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deletePair(pairCode: String): Result<Unit> {
        val docPath = "pairs/$pairCode"
        return try {
            requireUserId()
            require(PAIR_CODE_REGEX.matches(pairCode)) { "Invalid 6-digit pairing code." }
            db.collection("pairs").document(pairCode).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    class PairClaimException(message: String) : IllegalStateException(message)

    companion object {
        val PAIR_CODE_REGEX = Regex("^[0-9]{6}$")
    }
}
