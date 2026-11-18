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
    private Long parsePositiveId(String value){
        if(value == null || !value.matches("[1-9][0-9]{0,18}")){
            throw new IllegalArgumentException("ID格式不正确");
        }
        long id;
        try{
            id = Long.parseLong(value);
        }catch (NumberFormatException e){
            throw new IllegalArgumentException("ID超出允许范围");
        }
        return id;
    }

    /** 转换座位编号、拒绝重复并按数字升序排列。 */
    public List<Long> normalizeSeatIds(List<String> seatIds){
        if(seatIds == null || seatIds.size() < 1 || seatIds.size() > 4){
            throw new IllegalArgumentException("请选择1到4个座位");
        }
        List<Long> ids = new ArrayList<Long>();
        Set<Long> set = new HashSet<>();
        for(String seatId : seatIds){
            Long id = parsePositiveId(seatId);
            if(!set.add(id)){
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


    /** 校验 UUID 并转换为用户下单使用的统一幂等键。 */
    public String normalizeIdempotencyKey(String key) {
        if(key == null){
            throw new IllegalArgumentException("幂等键不能为空");
        }
        if(!key.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")){
            throw new IllegalArgumentException("幂等键必须是标准UUID格式");
        }
        return  "user:" + key.toLowerCase(Locale.ROOT);
    }


    /** 根据场次和已排序的座位编号生成手动选座摘要。 */
    public String createManualRequestHash(
            Long sessionId, List<Long> seatIds) {
        StringJoiner seatJoiner = new StringJoiner(",");
        for (Long seatId : seatIds) {
            seatJoiner.add(seatId.toString());
        }

        String content = "mode=MANUAL"
                + "&sessionId=" + sessionId
                + "&seatIds=" + seatJoiner;

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法生成请求摘要", e);
        }
    }
}
