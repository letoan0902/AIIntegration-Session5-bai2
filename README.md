# Bài 2: Tiêm mốc thời gian động vào System Prompt cho Agent đặt phòng

Mô hình ngôn ngữ không có đồng hồ nội tại — nó không biết hôm nay là ngày mấy trừ khi được cung cấp rõ ràng. Khi khách hỏi "đặt phòng từ ngày mai trong 3 ngày", mô hình hoặc bịa ra một ngày cụ thể hoặc chuyển thẳng chuỗi "ngày mai" vào tham số tool. Backend nhận tham số đó, gọi `LocalDate.parse("ngày mai")`, và ném ngay `DateTimeParseException` — request kết thúc bằng HTTP 500.

Controller ban đầu gặp lỗi ở đây:

```java
@RestController
@RequestMapping("/api/booking")
public class BookingController {
    private final ChatClient chatClient;
    public BookingController(ChatClient.Builder builder, BookingService bookingService) {
        this.chatClient = builder
                .defaultSystem("Bạn là trợ lý đặt phòng khách sạn. Hãy giúp khách hàng kiểm tra phòng trống.")
                .defaultTools(bookingService)
                .build();
    }
    @GetMapping("/check")
    public String checkRoom(@RequestParam String message) {
        return this.chatClient.prompt().user(message).call().content();
    }
}
```

## 1. Hai điểm yếu của controller ban đầu

Điểm yếu thứ nhất là `defaultSystem` được gọi một lần khi Spring khởi tạo bean. `ChatClient` là singleton — chuỗi system prompt bị đóng băng ngay tại thời điểm ứng dụng khởi động. Nếu sau này chèn ngày tháng vào đó, ngày đó sẽ là ngày máy chủ khởi động, không phải ngày thực tế lúc khách gọi API. Server chạy liên tục nhiều ngày thì mốc ngày này càng sai xa so với thực tế; lỗi không xuất hiện ngay khi deploy mà chỉ lộ ra sau vài ngày vận hành, khiến việc truy vết rất khó.

Điểm yếu thứ hai là system prompt hiện tại không có mốc thời gian và không có quy tắc định dạng tham số. Mô hình không được hướng dẫn phải trả ngày theo dạng `yyyy-MM-dd`, cũng không được cấp ngữ cảnh để tự quy đổi "ngày mai" thành một ngày ISO cụ thể. Hậu quả là tham số truyền vào tool có thể là chuỗi tương đối, ngày bịa, hoặc ngày định dạng sai — ba trường hợp này đều khiến backend nổ lỗi parse.

## 2. System Prompt thiết kế

```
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
```

## 3. Controller sau khi tối ưu

```java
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
```

## 4. Vì sao cách này triệt tiêu lỗi parse ngày

Gốc rễ của lỗi nằm ở chỗ mô hình sinh tham số từ ngôn ngữ tự nhiên, trong khi backend gọi `LocalDate.parse()` với định dạng mặc định ISO `yyyy-MM-dd`. Chuỗi "ngày mai" hay ngày bịa sai định dạng đều không thể parse được — `LocalDate.parse("ngày mai")` ném `DateTimeParseException` ngay lập tức, tool ném exception ra ngoài, và request sập với HTTP 500.

Tiêm `LocalDate.now()` theo mỗi request biến câu hỏi thời gian từ "kiến thức" (thứ mô hình không có) thành "phép cộng số học" (thứ mô hình thực hiện tốt khi được cấp mốc). Khi prompt nêu rõ "Hôm nay là ngày 2026-08-18" và khách hỏi "từ ngày mai trong 3 ngày", mô hình tính 2026-08-18 + 1 = 2026-08-19, ngày trả phòng = 2026-08-19 + 3 = 2026-08-22 — kết quả xác định, lặp lại được, không phụ thuộc vào bộ nhớ huấn luyện.

Phần "RÀNG BUỘC THAM SỐ" trong prompt đóng vai trò như một hợp đồng dữ liệu giữa tầng AI và tầng Java: mô hình cam kết chỉ truyền ngày ISO parse được, còn backend nhận tham số luôn đúng dạng mà `LocalDate.parse()` xử lý được. Hai tầng giao tiếp qua một giao thức đã thỏa thuận rõ ràng bằng ngôn ngữ mà mô hình hiểu.

Lý do phải dùng `.system()` trên từng request thay vì `defaultSystem` là vì `defaultSystem` chốt chuỗi ngay lúc `ChatClient` được build — đây là singleton Spring, khởi tạo một lần khi ứng dụng bắt đầu. Server chạy liên tục nhiều ngày thì mốc ngày trong `defaultSystem` chính là ngày khởi động máy chủ, không phải ngày hiện tại lúc khách gọi. Lỗi không lộ ra ngay khi deploy mà chỉ xuất hiện sau vài ngày vận hành, khiến việc truy vết trở nên rất khó. Gọi `.system()` tại từng request đảm bảo mốc ngày luôn là `LocalDate.now()` đúng tại thời điểm khách gọi API.

Cuối cùng, đây là chiến lược phòng thủ nhiều lớp: prompt chặn ở tầng ngôn ngữ bằng cách hướng dẫn mô hình sinh tham số đúng định dạng, còn tầng tool vẫn nên tự validate đầu vào độc lập — xử lý ngày quá khứ, khoảng ngày không hợp lệ, hay các biên trường hợp mô hình vẫn có thể mắc sai sót. Đó là chủ đề của một bản refactor phòng thủ riêng.
