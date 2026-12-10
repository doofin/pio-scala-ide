// includes
#include <Arduino.h>
#include <Wire.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SSD1306.h>

#define OLED_I2C_ADDR 0x3C // for 128x32 OLED
#define OLED_WIDTH 128
#define OLED_HEIGHT 32

// default i2c pins for STM32F3: SCL = PB6, SDA = PB7 (i2c1)
// and i2c2: SCL = PB10, SDA = PB11
// default i2c pins for STM32F401: SCL = PB6, SDA = PB7 (i2c1)

Adafruit_SSD1306 display(OLED_WIDTH, OLED_HEIGHT, &Wire, -1);

// pin definitions
// #define LED_BUILTIN PC13 // already defined

void blinkLED(int delayTime)
{
    aa
        // int delayTime = 500; // delay time in milliseconds
        // turn the LED on (HIGH is the voltage level)
        digitalWrite(LED_BUILTIN, HIGH);
    // wait for a second
    delay(delayTime);
    // turn the LED off by making the voltage LOW
    digitalWrite(LED_BUILTIN, LOW);
    // wait for a second
    delay(delayTime);
}
void drawLineMap(Adafruit_SSD1306 display)
{
    // the line map is a simple representation of the metro line, with two stops and an arrow indicating the direction of travel
    // start drawing a line and two circles to represent the stops
    // (x,y) is (30, 20) for the first stop
    display.setCursor(30, 0); // Start at top-left corner
    display.drawLine(30, 20, 82, 20, SSD1306_WHITE);
    display.fillCircle(30, 20, 2, SSD1306_WHITE);
    display.fillCircle(80, 20, 2, SSD1306_WHITE);
    // display.setCursor(55, 20); // an arrow
    // display.print(">");
}

void drawAllStop(Adafruit_SSD1306 display)
{

    display.setCursor(0, 0);
    // display.setTextSize(2);
    display.println(F("Shenzhen -> Beijing -> Copenhagen -> Oslo"));
    display.display(); // Show initial text
    // delay(100);

    // Scroll in various directions, pausing in-between:
    display.startscrollright(1, 0x0F);
    delay(2000);
    display.stopscroll();
    display.clearDisplay();
    display.display();
}

void drawL1()
{
    display.clearDisplay();

    display.setTextSize(1);
    // display.setTextSize(10, 12);         // Normal 1:1 pixel scale
    display.setTextColor(SSD1306_WHITE); // Draw white text
    display.setCursor(0, 0);             // Start at top-left corner
    display.setTextSize(2);
    display.print("L1 ");
    display.setTextSize(1);

    // drawLineMap(display);
    // the station names
    display.setCursor(0, 22); // Start
    display.print("Shenzhen -> Oslo");
    // drawAllStop(display);
    // display.setCursor(0, 25); // Start
    // display.drawCircle(10, 20, 10, SSD1306_WHITE);

    display.display();
    delay(2000);
}

void setup()
{
    // initialize LED digital pin as an output.
    pinMode(LED_BUILTIN, OUTPUT);
    // Wire.setSCL(PB8);
    // Wire.setSDA(PB9);

    // Initialise
    Wire.begin();

    if (!display.begin(SSD1306_SWITCHCAPVCC, OLED_I2C_ADDR))
    {
        Serial.println(F("SSD1306 allocation failed"));
        for (;;)
            ; // Don't proceed, loop forever
    }

    Serial.begin(115200);
    Serial.println("Hello, STM32F3!");

    // Show initial display buffer contents on the screen --
    // the library initializes this with an Adafruit splash screen.
    // display.display();
    drawL1();
    delay(2000); // Pause for 2 seconds
                 // display.clearDisplay();
                 // display.drawPixel(10, 10, SSD1306_WHITE);
                 // // display.drawChar("");

    // blinkLED(500);
    // blinkLED(500);
}

void loop()
{
    blinkLED(2000);
    // display overall line map
    // display.clearDisplay();
    // display.display();
    // drawL1();
    // delay(2000);

    // display the station names and scroll them
    // drawAllStop(display);
}
