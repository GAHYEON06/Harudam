package edu.sswu.harudam.local;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(tableName = "trips", indices = {@Index(value = {"ownerId", "startDate"})})
public class TripEntity {
    @PrimaryKey @NonNull public String id = "";
    @NonNull public String ownerId = "";
    @NonNull public String title = "";
    @NonNull public String startDate = "";
    @NonNull public String endDate = "";
    public long version;
    public boolean placesConfirmed;
    public long createdAt;
    public long updatedAt;
}
