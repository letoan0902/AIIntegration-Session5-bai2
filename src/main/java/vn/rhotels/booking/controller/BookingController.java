package vn.rhotels.booking.controller;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.web.bind.annotation.*;
import vn.rhotels.booking.service.BookingService;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@RestController
@RequestMapping("/api/booking")
public class BookingController {

    private final ChatClient chatClient;

    // System prompt dang text block, co placeholder {today} de tiem moc ngay theo tung request
    private static final String SYSTEM_TEMPLATE = """
            ## VAI TRÒ
            Bạn là trợ lý đặt phòng của R-Hotels. Nhiệm vụ duy nhất của bạn là giúp khách kiểm tra phòng trống và tư vấn đặt phòng.

            ## NHIỆM VỤ
            1. Đọc hiểu yêu cầu của khách, xác định loại phòng, ngày nhận phòng, số đêm lưu trú.
            2. Quy đổi mọi biểu thức thời gian tương đối sang ngày cụ thể dựa vào mốc hôm nay.
            3. Gọi tool kiểm tra phòng trống với tham số ngày đã quy đổi.
            4. Trả kết quả cho khách bằng tiếng Việt, nêu rõ ngày cụ thể đã tính.

            ## NGỮ CẢNH THỜI GIAN
            Hôm nay là ngày: {today}

            Quy tắc quy đổi:
            - ngày mai = hôm nay + 1 ngày
            - ngày kia = hôm nay + 2 ngày
            - "trong N ngày" nghĩa là lưu N đêm, ngày trả phòng = ngày nhận + N
            - cuối tuần này = thứ Bảy gần nhất (nếu hôm nay đã là thứ Bảy thì lấy thứ Bảy tuần sau)
            - tuần tới = thứ Hai của tuần kế tiếp

            ## RÀNG BUỘC THAM SỐ
            - Mọi tham số ngày truyền vào tool phải theo đúng định dạng yyyy-MM-dd, ví dụ: 2026-08-20.
            - Tuyệt đối không truyền chuỗi tương đối như "ngày mai", "tomorrow", "next week" vào tham số tool.
            - Nếu khách không cung cấp đủ thông tin (thiếu ngày, thiếu số đêm, thiếu loại phòng), hỏi lại khách trước — không tự suy đoán hay bịa ngày.

            ## ĐỊNH DẠNG TRẢ LỜI
            - Trả lời khách bằng tiếng Việt tự nhiên, lịch sự.
            - Luôn nêu rõ ngày cụ thể đã quy đổi để khách xác nhận trước khi tiến hành tra cứu.
            - Ví dụ: "Bạn muốn nhận phòng ngày 2026-08-21 và trả phòng ngày 2026-08-24, đúng không?"
            """;

    public BookingController(ChatClient.Builder builder, BookingService bookingService) {
        // khong dat defaultSystem tinh vi moc thoi gian phai duoc tiem moi theo tung request
        this.chatClient = builder
                .defaultTools(bookingService)
                .build();
    }

    @GetMapping("/check")
    public String checkRoom(@RequestParam String message) {
        // lay ngay hien tai cua may chu tai thoi diem request
        String today = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE);
        return this.chatClient.prompt()
                .system(sp -> sp.text(SYSTEM_TEMPLATE).param("today", today))
                .user(message)
                .call()
                .content();
    }
}
