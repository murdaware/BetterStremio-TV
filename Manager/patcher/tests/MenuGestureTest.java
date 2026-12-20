package com.betterstremio.tv;
public final class MenuGestureTest {
 static void eq(int actual,int expected){if(actual!=expected)throw new AssertionError("Expected "+expected+" but got "+actual);}
 public static void main(String[] args){
  MenuGesture m=new MenuGesture();
  eq(m.down(0),0);eq(m.up(80),0);eq(m.timer(429),0);eq(m.timer(430),MenuGesture.SINGLE);eq(m.timer(1000),0);
  m.reset();eq(m.down(1000),0);eq(m.timer(1549),0);eq(m.timer(1550),MenuGesture.HOLD);eq(m.timer(1900),0);eq(m.up(2000),0);
  m.reset();eq(m.down(3000),0);eq(m.up(3080),0);eq(m.down(3250),0);eq(m.up(3330),MenuGesture.DOUBLE);eq(m.timer(4000),0);
  m.reset();eq(m.down(5000),0);eq(m.up(5600),MenuGesture.HOLD);eq(m.timer(6000),0);
  m.reset();eq(m.down(7000),0);eq(m.up(7080),0);eq(m.down(7250),0);eq(m.timer(7800),MenuGesture.HOLD);eq(m.up(7900),0);
  m.reset();eq(m.down(8000),0);eq(m.up(8080),0);eq(m.down(8500),MenuGesture.SINGLE);eq(m.up(8550),0);eq(m.timer(8900),MenuGesture.SINGLE);
  m.reset();eq(m.down(9000),0);m.reset();eq(m.up(9600),0);eq(m.timer(10000),0);
  System.out.println("PASS: single tap, 550ms hold, double tap, hold after tap, delayed timer, cancellation; no duplicate gestures");
 }
}
