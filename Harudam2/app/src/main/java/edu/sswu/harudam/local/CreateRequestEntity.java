package edu.sswu.harudam.local;

import androidx.annotation.NonNull;
import androidx.room.Entity;

// No foreign key: the receipt deliberately outlives a deleted trip.
// Replaying its create request must not resurrect a deleted trip.
@Entity(tableName = "create_requests", primaryKeys = {"ownerId", "requestId"})
public class CreateRequestEntity {
    @NonNull public String ownerId = "";
    @NonNull public String requestId = "";
    @NonNull public String payloadHash = "";
    @NonNull public String tripId = "";
    public long createdAt;
}
