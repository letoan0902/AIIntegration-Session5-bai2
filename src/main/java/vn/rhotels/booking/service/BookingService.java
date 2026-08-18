package vn.rhotels.booking.service;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Service;

@Service
public class BookingService {

    // Gia lap ket qua tra phong; tham so phai o dang yyyy-MM-dd de LocalDate.parse khong nem exception
    @Tool(description = "Kiểm tra phòng trống tại R-Hotels. checkInDate và checkOutDate phải theo định dạng yyyy-MM-dd.")
    public String getRoomAvailability(String checkInDate, String checkOutDate, String roomType) {
        return String.format("Còn phòng %s từ %s đến %s tại R-Hotels.", roomType, checkInDate, checkOutDate);
    }
}
