package edu.sswu.harudam.local;

import androidx.room.Database;
import androidx.room.RoomDatabase;

@Database(entities = {TripEntity.class, PlaceEntity.class, CreateRequestEntity.class, ScheduleReceiptEntity.class, DailyMemoEntity.class},
    version = 2, exportSchema = false)
public abstract class TravelDatabase extends RoomDatabase {
    public abstract TravelDao travelDao();
}
