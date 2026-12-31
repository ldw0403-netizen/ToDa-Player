import com.todaplayer.app.DlnaCast;
import java.util.Arrays;
import java.util.Collections;

/** 로컬 주소 탐색 단위 테스트. DlnaCast만 컴파일해 실행한다. */
public class TestCastLanIp {
    static void eq(String want, String got, String label) {
        if (!want.equals(got)) throw new AssertionError(label + ": want=" + want + " got=" + got);
    }
    public static void main(String[] args) {
        // 같은 서브넷 wlan이 VPN 터널·모바일 데이터보다 우선
        eq("192.168.0.10", DlnaCast.chooseLanIp(Arrays.asList(
            "tun0|10.8.0.2|true|false",
            "rmnet_data0|10.120.0.3|true|false",
            "wlan0|192.168.0.10|true|false"), "192.168.0.20"), "wlan same subnet");
        // 꺼진 인터페이스는 제외 수준으로 밀린다
        eq("192.168.0.10", DlnaCast.chooseLanIp(Arrays.asList(
            "wlan0|192.168.0.99|false|false",
            "eth0|192.168.0.10|true|false"), "192.168.0.20"), "down interface");
        // 링크로컬·루프백·IPv6만 있으면 빈 문자열
        eq("", DlnaCast.chooseLanIp(Arrays.asList(
            "wlan0|169.254.1.2|true|false",
            "lo|127.0.0.1|true|false",
            "wlan0|fe80::1|true|false"), "192.168.0.20"), "unusable only");
        eq("", DlnaCast.chooseLanIp(Collections.emptyList(), "192.168.0.20"), "empty");
        if (!DlnaCast.isUsableIpv4("192.168.0.10")) throw new AssertionError("usable");
        if (DlnaCast.isUsableIpv4("0.0.0.0")) throw new AssertionError("zero");
        System.out.println("TestCastLanIp PASS");
    }
}
