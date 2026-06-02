package com.cinetix.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.*;
import java.util.stream.Collectors;

@SpringBootApplication
public class ApiGatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(ApiGatewayApplication.class, args);
    }

    static class Solution {
        public int[] topKFrequent(int[] nums, int k) {
            var strs =  new String[4];
            strs[0] = "a";
            strs[1] = "a";
            strs[2] = "a";
            strs[3] = "a";
            StringBuilder res = new StringBuilder();

            String res1 = new String();
            var time = System.nanoTime();
            for (String s : strs) {
//                res.append(s.length()).append('#').append(s);
                res1 += s.length() + "#" + s;
            }
            System.out.println((System.nanoTime() - time));
            return null;
        }
    }

}
