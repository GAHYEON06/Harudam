package edu.sswu.harudam.local;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(tableName = "places", foreignKeys = {
    @ForeignKey(entity = TripEntity.class, parentColumns = "id", childColumns = "tripId",
        onDelete = ForeignKey.CASCADE)
}, indices = {@Index("tripId")})
public class PlaceEntity {
    @PrimaryKey @NonNull public String id = "";
    @NonNull public String tripId = "";
    public int sourceOrder;
    @NonNull public String name = "";
    @NonNull public String address = "";
    @NonNull public String category = "OTHER";
    @NonNull public String sourceUrl = "";
    @Nullable public Double latitude;
    @Nullable public Double longitude;
    @Nullable public String visitDate;
    @Nullable public Integer visitOrder;
    @NonNull public String note = "";
    @Nullable public String visitTime;
}
