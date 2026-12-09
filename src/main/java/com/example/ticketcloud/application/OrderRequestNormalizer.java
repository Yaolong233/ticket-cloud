package com.example.ticketcloud.application;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** 校验下单参数并将购买内容转换为可比较的摘要。 */
@Component
public class OrderRequestNormalizer {

    /** 校验正整数格式并将字符串编号转换为 Long。 */
    private Long parsePositiveId(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("ID格式不正确");
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("ID超出允许范围");
        }
    }

    /** 转换座位编号、拒绝重复并按数字升序排列。 */
    public List<Long> normalizeSeatIds(List<String> seatIds) {
        if (seatIds == null || seatIds.isEmpty() || seatIds.size() > 4) {
            throw new IllegalArgumentException("请选择1到4个座位");
        }
        List<Long> ids = new ArrayList<>();
        Set<Long> set = new HashSet<>();
        for (String seatId : seatIds) {
            Long id = parsePositiveId(seatId);
            if (!set.add(id)) {
                throw new IllegalArgumentException("不能重复选择同一个座位");
            }
            ids.add(id);
        }
        ids.sort(Long::compareTo);
        return ids;
    }

    /** 将请求中的场次编号转换为正整数。 */
    public Long normalizeSessionId(String sessionId) {
        return parsePositiveId(sessionId);
    }

    /** 校验并归一化自动连座区域编码（去首尾空白并转大写）。 */
    public String normalizeZoneCode(String zoneCode) {
        if (zoneCode == null) {
            throw new IllegalArgumentException("区域编码不能为空");
        }
        String normalized = zoneCode.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.length() > 32) {
            throw new IllegalArgumentException("区域编码不能为空且长度不能超过32");
        }
        return normalized;
    }

    /** 校验自动连座张数（1~4）。 */
    public int normalizeAutoCount(Integer count) {
        if (count == null || count < 1 || count > 4) {
            throw new IllegalArgumentException("自动连座张数必须在1到4之间");
        }
        return count;
    }

    /** 校验 UUID 并转换为用户下单使用的统一幂等键。 */
    public String normalizeIdempotencyKey(String key) {
        if (key == null) {
            throw new IllegalArgumentException("幂等键不能为空");
        }
        if (!key.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            throw new IllegalArgumentException("幂等键必须是标准UUID格式");
        }
        return "user:" + key.toLowerCase(Locale.ROOT);
    }

    /** 根据场次和已排序的座位编号生成手动选座摘要。 */
    public String createManualRequestHash(Long sessionId, List<Long> seatIds) {
        StringJoiner seatJoiner = new StringJoiner(",");
        for (Long seatId : seatIds) {
            seatJoiner.add(seatId.toString());
        }
        String content = "mode=MANUAL"
                + "&sessionId=" + sessionId
                + "&seatIds=" + seatJoiner;
        return sha256Hex(content);
    }

    /** 根据场次、归一化区域编码和张数生成自动连座摘要。 */
    public String createAutoRequestHash(Long sessionId, String normalizedZoneCode, int count) {
        String content = "mode=AUTO"
                + "&sessionId=" + sessionId
                + "&zoneCode=" + normalizedZoneCode
                + "&count=" + count;
        return sha256Hex(content);
    }

    private String sha256Hex(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法生成请求摘要", e);
        }
    }
}
