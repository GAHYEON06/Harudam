package edu.sswu.harudam.local;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;

@Entity(tableName = "schedule_receipts", primaryKeys = {"ownerId", "tripId", "baseVersion"},
    foreignKeys = {@ForeignKey(entity = TripEntity.class, parentColumns = "id", childColumns = "tripId",
        onDelete = ForeignKey.CASCADE)}, indices = {@Index("tripId")})
public class ScheduleReceiptEntity {
    @NonNull public String ownerId = "";
    @NonNull public String tripId = "";
    public long baseVersion;
    @NonNull public String payloadHash = "";
    public long resultVersion;
}
