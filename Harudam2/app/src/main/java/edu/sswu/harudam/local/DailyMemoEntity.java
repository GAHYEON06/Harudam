package edu.sswu.harudam.local;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;

@Entity(tableName = "daily_memos", primaryKeys = {"tripId", "date"}, foreignKeys = {
    @ForeignKey(entity = TripEntity.class, parentColumns = "id", childColumns = "tripId",
        onDelete = ForeignKey.CASCADE)
})
public class DailyMemoEntity {
    @NonNull public String tripId = "";
    @NonNull public String date = "";
    @NonNull public String text = "";
}
