package edu.sswu.harudam.local;

import androidx.annotation.Nullable;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Update;
import java.util.List;

@Dao
public interface TravelDao {
    @Query("SELECT * FROM daily_memos WHERE tripId = :tripId ORDER BY date")
    List<DailyMemoEntity> listMemos(String tripId);

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    void saveMemo(DailyMemoEntity memo);

    @Query("SELECT * FROM trips WHERE ownerId = :ownerId ORDER BY startDate DESC, createdAt DESC, id")
    List<TripEntity> listTrips(String ownerId);

    @Nullable @Query("SELECT * FROM trips WHERE id = :tripId LIMIT 1")
    TripEntity findTrip(String tripId);

    @Query("SELECT * FROM places WHERE tripId = :tripId ORDER BY sourceOrder, id")
    List<PlaceEntity> listPlaces(String tripId);

    @Nullable @Query("SELECT * FROM create_requests WHERE ownerId = :ownerId AND requestId = :requestId LIMIT 1")
    CreateRequestEntity findCreateRequest(String ownerId, String requestId);

    @Nullable @Query("SELECT * FROM schedule_receipts WHERE ownerId = :ownerId AND tripId = :tripId AND baseVersion = :baseVersion LIMIT 1")
    ScheduleReceiptEntity findScheduleReceipt(String ownerId, String tripId, long baseVersion);

    @Insert void insertTrip(TripEntity trip);
    @Insert void insertPlaces(List<PlaceEntity> places);
    @Insert void insertCreateRequest(CreateRequestEntity request);
    @Insert void insertScheduleReceipt(ScheduleReceiptEntity receipt);
    @Update int updateTrip(TripEntity trip);
    @Update int updatePlaces(List<PlaceEntity> places);

    @Query("DELETE FROM trips WHERE id = :tripId AND ownerId = :ownerId")
    int deleteTrip(String ownerId, String tripId);
}
