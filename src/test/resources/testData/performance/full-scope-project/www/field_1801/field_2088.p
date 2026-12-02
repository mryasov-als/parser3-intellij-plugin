@field_700[]
TestType_2089: https://test.com
field_2090 10 field_2091


@auto[]
$TestType_1854[^TestType_1854::create[]]

# Тестовый комментарий
$TestType_2012[^TestType_2012::create[]]
$TestType_22[^TestType_22::create[]]
^if(!$MAIN:TestType_2093){
	$session[^self.field_2094[]]
}

^if(!def $env:HTTP_USER_AGENT){^use[field_2095.p]}

@field_2094[][locals]
$now[^date::now[]]
$s[^now.sql-string[]]
$s[^s.match[\TestType_591+][g]{field_600}]
$field_680[/../field_1931/field_2096]
$list[^file:list[$field_680]]
^list.menu{
	^file:delete[$field_680/$list.name]
}
$result[$field_680/$s]
$e[ ]
^e.save[$result]

@field_2097[]
$result(-f $session || $MAIN:TestType_2093)

@field_2098[text][locals]
$now[^date::now[]]
$field_2092[^now.sql-string[]	$text^#0A]
^field_2092.save[append;log.p]

@field_2099[]
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий

^field_2101{^field_238[]}
$result[]


@field_238[]
^if(-f '/field_1801/field_2102.log.p'){^file:delete[/field_1801/field_2102.log.p]}
^if($env:REMOTE_ADDR ne 'test_address'){
	^field_2102[field_2103]^self.field_2103[]
	^field_2102[field_2104]^self.field_2104[]
	^memory:compact[]
	^if(^field_2097[]){^field_2102[field_2105]^self.field_2105[] ^memory:compact[]}
	^if(^field_2097[]){^field_2102[field_2106]^self.field_2106[] ^memory:compact[]}
	^if(^field_2097[]){^field_2102[field_2107]^self.field_2107[]}
	^if(^field_2097[]){^field_2102[field_2108]^self.field_2108[]}
	^if(^field_2097[]){^field_2102[field_2109]^self.field_2109[]}
	^if(^field_2097[]){^field_2102[field_2110]^self.field_2110[]}
	^if(^field_2097[]){^field_2102[field_2111]^self.field_2111[]}
	^if(^field_2097[]){^field_2102[field_2112]^self.field_2112[]}
	^if(^field_2097[]){^field_2102[delete]^self.delete[] ^memory:compact[]}
	^if(^field_2097[]){^field_2102[field_2113]^self.field_2113[]}
	^if(^field_2097[]){^field_2102[field_2114]^self.field_2114[]}
	^if(^field_2097[]){^field_2102[field_2115]^self.field_2115[]}
	^if(^field_2097[]){^field_2102[field_2116]^field_2116[]}
	^if(^field_2097[]){^field_2102[field_2117]^field_2117[]}
	^if(^field_2097[]){^field_2102[field_2118]^field_2118[]}
	^if(^field_2097[]){^field_2102[field_2119]^field_2119[]}
	^if(^field_2097[]){^field_2102[field_2120]^field_2120[]}
	^if(^field_2097[]){^field_2102[field_2121]^field_2121[]}
	^if(^field_2097[]){^field_2102[field_2122]^field_2122[]}
	^if(^field_2097[]){^field_2102[field_2123]^field_2123[]}
	^if(^field_2097[]){^field_2102[field_2124]^field_2124[]}
}

@field_2103[][locals]
^TestType_2012.field_1764.foreach[;v]{
	^field_2125[$v.user_id]
	^if(!^field_2097[]){^break[]}
}


@field_2125[user_id][locals]
$dt[^date::now[]]
^dt.roll[month](-1)
$list[^TestType_2012.field_33[users/$user_id/field_1785?field_2126=1252&from=^dt.sql-string[date]]]
^if($list.field_2127){
	$field_403[^hash::sql{select uuid from field_1785 where uuid in (^list.field_2127.foreach[k;v]{'$v.uuid'}[,])}]
	$field_2128[^hash::sql{select id from field_2129 where field_2130 in (^list.field_2127.foreach[k;v]{'$v.uuid'}[,])}]
	^list.field_2127.foreach[k;v]{
		^if($v.field_2129){
			$field_2131(true)
			^v.field_2129.foreach[;field_2062]{
				^if($field_2062.status ne 'field_2131'){
					$field_2131(false)
				}
			}
			^if($field_2131){
				^if(!^field_403.contains[$v.uuid]){
					^void:sql{insert into field_1785 set
						field_2132 = '^self.field_2133[]',
						uuid = '$v.uuid',
						id = $v.id,
						field_2075 = '$v.field_2075',
						field_2134 = '$v.field_2134',
						field_2135 = '^v.field_2135.trim[]',
						field_2136 = '^self.field_2137[$v.field_2136]',
						field_690 = $v.field_690,
						field_2138 = $v.field_2138
					}
				}
				^v.field_2129.foreach[;field_2062]{
					^if(!^field_2128.contains[$field_2062.id]){
						^void:sql{insert into field_2129 set
							id = '$field_2062.id',
							field_2130 = '$field_2062.field_2130',
							field_2139 = '^self.field_2137[$field_2062.field_2139]',
							field_2140 = '^self.field_2137[$field_2062.field_2140]',
							field_2141 = '$field_2062.field_2141',
							field_2142 = '$field_2062.field_2142',
							field_2143 = '$field_2062.field_2143',
							field_2144 = '$field_2062.field_2144'
						}
					}
				}
			}
		}
	}
}

@field_2133[]
$result[^math:uuid[]]
^while(^int:sql{select count(*) from field_1785 where field_2132 = '$result'}){
	$result[^math:uuid[]]
}

@field_2137[field_2145]
$dt[^date::create[$field_2145]]
$dt[^date::create($dt)]
$result[^dt.sql-string[]]


@field_2104[field_2146][locals]
$list[^table::sql{
	SELECT
		id, field_2141, field_2139, field_2142, field_2143
	FROM
		field_2129
	WHERE
		^if(def $field_2146){
			id = '$field_2146'
			AND field_2147 is null
		}{
			(
				field_2148 is null
				OR (field_2147 is null and field_2148 < TestType_2149(TestType_2150(), field_2151 1 hour))
			)
			AND field_2139 >= TestType_2149(now(), TestType_2152 10 day)
		}
		AND field_2143 IS NOT NULL
}]
^list.menu{
	^break(!^field_2097[])
	^void:sql{update field_2129 set field_2148 = now() where id = '$list.id'}
	$f[^curl:load[
		$.field_24[^taint[as-is][$list.field_2143]^if(^list.field_2143.pos[?] > -1){&;?}field_2077=$TestType_2012.field_25]
		$.field_39(20)
		$.field_38(false)
		$.mode[binary]
# Тестовый комментарий
	]]
	^if(def $f.TestType_60){
		$f[^curl:load[
			$.field_24[^taint[as-is][$f.TestType_60]]
			$.field_39(10 * 60)
			$.field_38(false)
			$.mode[binary]
# Тестовый комментарий
		]]
		^f.save[binary;/files/^list.id.mid(0;1)/${list.id}.$list.field_2141]
		$f[]
		^memory:compact[]
		^void:sql{update field_2129 set field_2147 = now() where id = '$list.id'}
	}{
		^void:sql{update field_2129 set field_2148 = NULL where id = '$list.id'}
	}
}



@field_2108[]
$field_2153[^TestApi:field_53[https://test.com]]
^if($field_2153.data){
	^void:sql{update field_1785 set field_2154 = 1 where id in (^field_2153.data.foreach[;v]{$v.field_2155}[,])}
}


$list[^table::sql{select distinct id, field_2136 from field_1785 where field_2156 is null and field_690 > 0 and field_2136 > field_2157(now(), field_2151 1 month)}]
^if(!$list){^return[]}

$field_87[^hash::create[]]
^if($list){
	$field_1975[^table::sql{
		select
			m.id, m.field_2158, z.field_2159, 'z' AS field_2160
		from
			field_1975.field_2161 AS z,
			field_1975.field_2162 AS m
		where
			z.field_2159 in (^list.menu{$list.id}[,])
			AND m.field_2163 = z.id
	}]
	^field_1975.join[^table::sql{
		select
			m.id, m.field_2158, m.field_2164 AS field_2159, 'k' AS field_2160
		FROM
			field_1975.field_2162 AS m
		WHERE
			m.field_2164 in (^list.menu{$list.id}[,])
	}]

	^if($field_1975){
		$users[^table::sql{
			SELECT
				field_571.field_2159, field_571.field_2165, field_571.field_2166,
				p.field_674,
				field_2167.field_674 AS field_2168
			FROM
				field_1975.field_2169 AS field_571
					LEFT JOIN field_1975.field_1805 AS p ON p.field_697 = field_571.field_697,
				field_1975.field_1805 AS field_2167,
				field_1975.field_2162 AS m
			WHERE
				m.id in (^field_1975.menu{$field_1975.id}[,])
				AND m.id = field_571.field_2159
				AND m.field_2170 = field_2167.field_697
		}]
		$field_2171[^table::sql{SELECT field_2159, name, value FROM field_1975.field_2172 WHERE field_2159 in (^field_1975.menu{$field_1975.id}[,])}]
		^field_1975.menu{
			$field_2173(0)
			$m[^users.select($users.field_2159 == $field_1975.id)]
			$field_2174[^hash::create[]]
			^m.menu{
				^if(def $m.field_674 || def $m.field_2165){
					$field_2174.[^field_2174._count[]][
						^if(def $m.field_674){
							$.field_2175[$m.field_674]
							^if($m.field_674 eq $m.field_2168){
								$.field_2176(1)
							}
						}{
							$.field_2165[$m.field_2165]
							^if(def $m.field_2166){
								$.field_2166[$m.field_2166]
							}
							$field_2173(1)
						}
					]
				}
			}
			^if(!^m.select($m.field_674 eq $m.field_2168)){
				$field_2174.[^field_2174._count[]][
					$.field_2175[$m.field_2168]
					$.field_2176(1)
				]
			}

			$field_87.[$field_1975.field_2159][
				$.id[$field_1975.field_2159]
				$.type[field_1975]
				$.field_2158($field_2173 || $field_1975.field_2158)
				$.field_2177(^field_2171.select($field_2171.field_2159 == $field_1975.id && $field_2171.name eq 'field_2178'))
				$.users[$field_2174]
			]
		}
	}

	$field_47[^TestApi:field_47[https://www.field_1758.field_1205/field_47/field_50/?field_786=field_1971&field_2179=^list.menu{$list.id}[,]]]
	^field_47.foreach[k;v]{
		$name[$v.field_1865 $v.field_1866]

		$i(1)
		$field_87.[$k][
			$.type[m]
			$.id[$k]
			$.field_2158(1)
			$.users[
				$.0[
					$.field_2175[$v.field_2175]
					$.field_2176(1)
				]
				$.1[
					$.field_2180[^name.trim[]]
					$.field_2165[$v.field_1874]
				]
				^v.users.foreach[;field_2181]{
					^i.inc[]
					$.[$i][$.field_2175[$field_2181]]
				}
			]
			^if($v.field_2171){
				$.field_2171[$v.field_2171]
			}
		]
	}
}

^field_87.foreach[k;v]{
	^void:sql{delete from field_2182 where field_2159 = $v.id}
	^v.users.foreach[field_2183;field_2062]{
		^void:sql{insert into field_2182 set
			^field_2062.foreach[field_2184;field_2185]{
				$field_2184 = '^taint[sql][$field_2185]',
			}
			field_2159 = $v.id
		}
	}
	^void:sql{update field_1785 set field_2156 = '$v.type', field_2177 = ^if($v.field_2177){1;0}, field_2186 = ^if($v.field_2158){1;0} ^if($v.field_2171){, field_2187 = '^taint[sql][^json:string[$v.field_2171]]'} where id = $v.id}
}


@field_2110[field_1949][locals]
^if(!($field_1949 is 'hash')){$field_1949[^hash::create[]]}

$now[^date::now[]]
$TestType_1854[^TestType_1854::create[]]
$TestType_1853[^TestType_1853::create[]]

# Тестовый комментарий
^if(!$field_1949.field_2189){
	$list[^table::sql{
		select
			id, field_2165, field_2190
		from
			field_2182
		where
			^if(def $form:field_2191 || ($now.hour == 5 && $now.minute == 0)){
				field_2165 is not null AND field_2165 <> '' and field_2190 = 0
				AND field_2159 in (SELECT id FROM field_1785 WHERE field_2136 >= field_2157(now(), field_2151 1 month))
			}{
				(
					(field_2165 is not null AND field_2165 <> '' and field_2190 is NULL)
					OR (field_2190 > 0 AND field_2192 is null)
				)
			}
	}]

	^list.menu{
		^break(!^field_2097[])
		$field_2193[^TestType_1854.field_33[field_786=field_2194&first=1&value=^if($list.field_2190){field_848.field_1859.field_1205/field_1805/$list.field_2190;$list.field_2165}]]
		^if($field_2193){
			^void:sql{update field_2182 set
				field_2195 = '^taint[sql][$field_2193.name]',
				field_2196 = '^taint[sql][$field_2193.field_2197]',
				field_2190 = '$field_2193.field_697',
				field_2192 = '$field_2193.field_2198',
				^if($field_2193.field_2199){
					^field_2193.field_2199.foreach[;field_2200]{
						^field_2200.delete[title]
					}
					field_2201 = '^taint[sql][^json:string[$field_2193.field_2199]]',
				}
				^if($field_2193.field_2202){
					^field_2193.field_2202.foreach[;field_2203]{
						^field_2203.delete[title]
					}
					field_2204 = '^taint[sql][^json:string[$field_2193.field_2202]]',
				}
				field_2205 = '$field_2193.field_698',
				field_2206 = '$field_2193.field_1897'
				WHERE id = $list.id
			}
		}{
			^void:sql{update field_2182 set field_2190 = 0 WHERE id = $list.id}
		}
	}
}

^if(!$field_1949.field_2189){
	$list[^table::sql{
		select
			m.id, m.field_2159, m.field_2190, m.field_2192, m.field_2201, m.field_2205, m.field_2204, m.field_2206, r.field_2207, r.field_2208
		from
			field_2182 AS m,
			field_1785 AS r
		where
			(m.field_2209 is null OR m.field_2210 = 1)
			AND m.field_2190 > 0
			AND r.id = m.field_2159
			AND r.field_2211 is not null
# Тестовый комментарий
	}]
}{
	$field_1899[^TestType_1854.field_33[field_786=field_2214&field_1907=14,16,17&status=open]]
	$list[^table::sql{
		SELECT
			m.id, m.field_2159, m.field_2190, m.field_2192, m.field_2201, m.field_2205, m.field_2204, m.field_2206, r.field_2207, r.field_2208
		FROM
			field_2182 AS m,
			field_1785 AS r
		WHERE
			m.field_2209 > 0
			AND m.field_2205 in (^field_1899.foreach[id;]{$id}[,])
			AND r.field_2207 is not null
			AND r.field_2215 is null
			AND r.id = m.field_2159
			AND r.field_690 >= 5
		GROUP BY m.field_2159
	}]
}

$add[^hash::create[]]
^list.menu{
	^break(!^field_2097[])
	$r[^table::sql{select field_2136, field_2132 from field_1785 where id = $list.field_2159 and field_690 > 0 order by field_2136 limit 1}]
	$field_1805[^TestType_1854.field_1936[$list.field_2190]]
	$m[^field_2216[field_2132 = '$r.field_2132']]
	$dt[^date::create[$r.field_2136]]
	$field_700[$m.field_2217]
	$field_2218[^field_2219[$m]]

	$field_698(0)

	$field_2187[^table::sql{select field_2187 from field_1785 where id = $list.field_2159}]
	^if(def $field_2187.field_2187){
		$field_2187[^json:parse[^taint[as-is][$field_2187.field_2187]]]
		^field_2187.foreach[;v]{
			^if($v.name eq 'field_2205'){
				$field_698($v.value)
			}
		}
	}

	^if(!$field_698){
		$field_1899[^TestType_1854.field_33[field_786=field_2220&field_697=$field_1805.id&field_2221=open]]
		^if($field_1899){
			$field_1899[^field_1899.at[first]]
			$field_698[$field_1899.id]
		}
	}

	$field_48[
		$.field_693[$m.field_2222]
		$.type[field_694]
		$.field_700[$field_700]
		$.field_697($list.field_2190)
		$.field_1901[$.[$field_1805.field_1879][]]
		$.field_1899[^hash::create[]]
		$.field_1900[^hash::create[]]
		$.field_2223[1]
	]
	^if($field_698){
		$field_48.field_1899.[$field_698][]
	}
	^if(def $list.field_2205){
		$field_48.field_1899.[$list.field_2205][]
	}
	^if(def $list.field_2201){
		$field_2224[^json:parse[^taint[as-is][$list.field_2201]]]
		^field_2224.foreach[;field_2225]{
			$field_48.field_1899.[$field_2225.id][]
		}
	}
	^if(def $list.field_2206){
		$field_48.field_1900.[$list.field_2206][]
	}
	^if(def $list.field_2204){
		$field_2226[^json:parse[^taint[as-is][$list.field_2204]]]
		^field_2226.foreach[;field_2227]{
			$field_48.field_1900.[$field_2227.id][]
		}
	}

	^field_48.add[^self.field_2228[$list.field_2159]]
	$dt[^date::create[$dt]]
	$dt[^dt.sql-string[]]
	$field_48.field_695[^dt.mid(0;10)]
	$field_48.field_696[^dt.mid(11;5)]

	$field_2229[^field_2230[$m]]
	^if(def $field_2229){
		$field_48.field_700[$field_48.field_700<br /><br />^#0A^#0A<div class="field_2231">$field_2229</div>]
	}

	^if(def $field_2218){
		$field_48.field_700[$field_48.field_700 $field_2218]
	}
	
	^rem{Тестовый комментарий: field_2232 field_2233 "TestType_2234 field_92 TestType_2235 field_2236 field_2237 TestType_2238" field_116 field_2239.field_2240.}
	$field_2241[^TestType_1854.field_33[field_786=field_2242&date=${field_48.field_695}&type=field_694&field_697=$field_48.field_697]]
	$field_2243[^table::create{id	dt	field_192}]
	$dt[^date::create[$dt]]
	^field_2241.foreach[;v]{
		^continue(!def $v.field_2244 || !def $v.field_695)
		$field_2245[^date::create[$v.field_695 $v.field_2244]]
		$minute(^math:abs($field_2245 - $dt) * 24 * 60)
		^if($minute <= 30){
			^field_2243.append{$v.id	$v.field_695 $v.field_2244	$v.field_192}
		}
	}

	^if(!$field_1949.field_2189){
		^if(!$field_2243){
			$field_2241[^TestType_1854.field_33[field_786=field_2242&date=${field_48.field_695}&type=field_196&field_697=$field_48.field_697]]
			^field_2241.foreach[;v]{
				^continue(!def $v.field_2244 || !def $v.field_695)
				$field_2245[^date::create[$v.field_695 $v.field_2244]]
				$minute(^math:abs($field_2245 - $dt) * 24 * 60)
				^if($minute <= 30 && ^v.field_693.pos[TestType_2246.] == 0){
					^field_2243.append{$v.id	$v.field_695 $v.field_2244	$v.field_192}
				}
			}
		}

		^if($field_2243){
			^field_2243.menu{
				$field_1887[^TestType_1853.field_1887[$field_2243.id;
					$.field_700[$field_48.field_700]
				]]
			}
			^void:sql{update field_2182 set field_2209 = $field_2243.id, field_2210 = 0 where id = $list.id}
		}{
			$n[^TestType_1853.field_1884[$field_48]]
			^void:sql{update field_2182 set field_2209 = $n.id, field_2210 = 0 where id = $list.id}
		}
	}{
		$field_2247[^list.field_2207.match[\n][g]{<br />}]
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
		$field_48.field_693[TestType_2254 field_116 field_2255 field_2256: field_1209 field_2253]
		$field_2257[]
		$field_2258[^field_2247.match[TestType_2254\s+field_2259,\s+field_2260\s+(\d+)\s+field_1214\s+(\d+)\s+field_2261][i]{
			$field_48.field_693[TestType_2254 field_116 field_2255 field_2256: field_2260 ${match.1} field_1214 ${match.2} field_2262]
			$field_2257($match.1)
		}]
		$field_48.type[field_196]
# Тестовый комментарий
		$field_48.field_700[$field_700<br /><br />^#0A^#0A$field_2247]
		^if($field_2243){
			$field_48.dt[^date::create[$field_2243.dt]]
			$field_48.field_192[$field_2243.field_192]
		}{
			$field_48.dt[^date::create[$field_48.field_695 $field_48.field_696]]
		}
		$field_48.dt[^date::create($field_48.dt + 1/24)]
# Тестовый комментарий
# Тестовый комментарий
		$add.[$list.field_2208][
			$.field_2243[$field_2243]
			$.field_2241[$field_2241]
			$.field_2208[$list.field_2208]
			$.field_48[$field_48]
			$.field_2257[$field_2257]
		]
	}
}

# Тестовый комментарий

^add.foreach[;v]{
	^break(!^field_2097[])
	$n[^TestType_1853.field_1884[$v.field_48]]
	^void:sql{update field_1785 set field_2263 = '$n.id', field_2215 = now() where field_2208 = $v.field_2208}
	^if(def $v.field_2257 && $v.field_48.field_698){
		$update[^TestType_1853.field_1904[$v.field_48.field_698;
			$.field_2264($v.field_2257)
		]]
	}
}

# Тестовый комментарий

@delete[][locals]
^TestType_2012.field_1764.foreach[;v]{
	^field_2265[$v.user_id]
	^if(!^field_2097[]){^break[]}
}

@field_2265[user_id][locals]
$dt[^date::now[]]
^dt.roll[month](-1)
$list[^TestType_2012.field_33[users/$user_id/field_1785?field_2126=1252&from=^dt.sql-string[date]]]
^if($list.field_2127){
	^list.field_2127.foreach[k;v]{
		$dt[^field_2137[$v.field_2136]]
		$dt[^date::create[$dt]]
		^if($v.field_2138 && ^int:sql{select count(*) from field_2129 where field_2130 = '$v.uuid' and field_2147 is not null} == $v.field_2138){
			$uuid[$v.uuid]
			^if(^uuid.pos[/] > -1){
				$uuid[^uuid.js-escape[]]
				$uuid[^uuid.js-escape[]]
				$uuid[^uuid.replace[/;%field_2266]]
				$uuid[^uuid.replace[+;%field_2267]]
			}
			$field_239(^TestType_2012.field_239[field_2127/$uuid/field_1785])
# $field_239(^TestType_2012.field_239[field_2127/$v.id/field_1785]) Тестовый комментарий
		}
	}
}


@field_2111[][locals]
$list[^table::sql{select id from field_1785 where field_2136 >= field_2157(now(), field_2151 7 day) AND field_2268 = 0 AND field_2269 = 0}]
^if(!$list){^return[]}
$field_1975[^table::sql{
	SELECT
		m.field_2155, m.field_2164, m.field_2270
	FROM
		field_1975.field_2162 AS m
	WHERE
		m.field_2270 > 0
		AND (
			m.field_2155 in (^list.menu{'$list.id'}[,])
			OR m.field_2164 in (^list.menu{'$list.id'}[,])
		)
}]
^field_1975.menu{
	^void:sql{update field_1785 set field_2269 = $field_1975.field_2270 where id = '^if(def $field_1975.field_2164){$field_1975.field_2164;$field_1975.field_2155}'}
}
^void:sql{update field_1785 set field_2268 = 1 where id in (^list.menu{$list.id}[,])}


@field_2112[][locals]
$list[^table::sql{select id, field_2159, field_2165 from field_2182 where field_2165 is not null and field_2271 = 0}]


^list.menu{
	^break(!^field_2097[])
	^field_2272{
		$field_1760[^table::sql{select id, field_1874 from users where field_1874 = '$list.field_2165' and locate('@field_1859.field_1205', field_1874) = 0 and locate('@field_1758.field_1205', field_1874) = 0 and locate('@field_1758.com', field_1874) = 0}]
	}
	^if(!$field_1760){
		^void:sql{update field_2182 set field_2271 = 4 where id = $list.id}
	}{
		^field_2272{
			$field_2273[^table::sql{
				SELECT
					p.id, p.name
				FROM
					field_2273 AS p,
					field_2274 AS field_2275
				WHERE
					p.id = field_2275.field_2276
					AND field_2275.user_id = $field_1760.id
				ORDER BY p.id DESC
			}]
		}
		^if($field_2273){
			$field_2277[^table::sql{select field_2276, field_2278 from field_2279 where field_2276 in (^field_2273.menu{$field_2273.id}[,]) order by field_2276 desc}]
			^if(!$field_2277){
				$field_2278(^self.field_2280[$field_2273.id])
			}{
				$field_2281[^field_2273.select($field_2273.id > $field_2277.field_2276)]
				^field_2281.menu{
					$field_2278(^self.field_2280[$field_2281.id])
				}
			}
			$field_2277[^table::sql{select field_2276, field_2278 from field_2279 where field_2276 in (^field_2273.menu{$field_2273.id}[,]) order by field_2276 desc}]
			^field_2277.menu{
				^if(!^int:sql{select count(*) from field_2282 where field_2276 = $field_2277.field_2276 AND field_2278 = $field_2277.field_2278 AND field_2159 = $list.field_2159}){
					^void:sql{insert into field_2282 set field_2276 = $field_2277.field_2276, field_2278 = $field_2277.field_2278, field_2159 = $list.field_2159}
				}
			}
			^void:sql{update field_2182 set field_2271 = 2 where id = $list.id}
		}{
			^void:sql{update field_2182 set field_2271 = 5 where id = $list.id}
		}
	}
}

# Тестовый комментарий
$list[^table::sql{
	SELECT
		r.field_2132, r.id, r.id AS field_2159, r.field_2269,
		c.field_2285
	FROM
		field_1785 AS r
		LEFT JOIN field_2282 AS c ON r.id = c.field_2159
	WHERE
		r.field_2269 > 0
		AND c.field_2285 is null
	GROUP BY r.id
}]

^list.menu{
	$field_2277[^table::sql{select field_2276, field_2278 from field_2279 where field_2276 = $list.field_2269 order by field_2276 desc}]
	^if(!$field_2277){
		$field_2278(^self.field_2280[$list.field_2269])
	}
	$field_2277[^table::sql{select field_2276, field_2278 from field_2279 where field_2276 = $list.field_2269 order by field_2276 desc}]
	^field_2277.menu{
		^if(!^int:sql{select count(*) from field_2282 where field_2276 = $field_2277.field_2276 AND field_2278 = $field_2277.field_2278 AND field_2159 = $list.field_2159}){
			^void:sql{insert into field_2282 set field_2276 = $field_2277.field_2276, field_2278 = $field_2277.field_2278, field_2159 = $list.field_2159}
		}
	}
}

# Тестовый комментарий
$list[^table::sql{
	select
		c.id, c.field_2278, c.field_2159
	from
		field_2282 AS c,
		field_1785 AS r
	where
		c.field_2285 is null
		AND r.id = c.field_2159
		^if($env:REMOTE_ADDR eq 'test_address'){AND c.field_2159 = 1274}
		AND (field_2212(r.field_2136, TestType_2152 field_690 TestType_2213) <= field_2157(now(), field_2151 3 hour) OR r.field_2211 is not null)
}]
^if($form:field_137 eq 'field_2289'){
	^field_130[
		$.[list (^list.count[])][$list]
	]
}

^list.menu{
	^break(!^field_2097[])
	$m[^field_2216[r.id = $list.field_2159]]
	^continue(!$m)
	$field_1611[$m.field_2217]

	$field_2229[^field_2230[$m]]
	^if(def $field_2229){
		$field_1611[$field_1611<br /><br />^#0A^#0A$field_2229]
	}

	$field_34[^hash::create[]]
	^try{
		$field_34[^TestType_22.field_34[/comments/field_2290/$list.field_2278;
			$.body[$field_1611]
		]]
		^if($form:field_137 eq 'field_2289'){
			^field_130[$list.id, field_686]
		}
	}{
		$field_46.field_348(1)
		^if($form:field_137 eq 'field_2289'){
			^field_130[
				$.[$list.id, field_687:][$field_46]
				$.field_1611[$field_1611]
			]
		}
	}
	^if(!$field_34){
		$field_2291[^TestType_22.field_33[/comments/field_2290/$list.field_2278;;1]]
		^if($field_2291.status == 1275){
			$field_34[
				$.field_2292[
					$.id[0]
				]
			]
		}
	}
	^if($field_34.field_2292){
		^void:sql{update field_2282 set field_2285 = $field_34.field_2292.id where id = $list.id}
	}
}
^if($form:field_137 eq 'field_2289'){
	^field_44[!]
}


# Тестовый комментарий
$list[^table::sql{
	SELECT
		r.id, c.field_2276
	FROM
		field_1785 AS r,
		field_2282 AS c
	WHERE
		r.id = c.field_2159
		AND r.field_2269 = 0
	GROUP BY r.id
}]
^list.menu{
	^void:sql{update field_1785 set field_2269 = $list.field_2276 where id = $list.id}
}


@field_2280[field_2276;title][locals]
^if(!def $title){$title[TestType_2296 field_2297]}
^try{
	$field_2290[^TestType_22.field_34[field_2273/$field_2276/field_2277;
		$.name[$title]
		$.field_2298(true)
	]]
}{
	^field_44[
		$.TestType_2299[
			$.field_2276[$field_2276]
			$.field_46[$field_46]
		]
	]
}
$result($field_2290.field_2292.id)
^void:sql{insert into field_2279 set field_2276 = $field_2276, field_2278 = $result}


@field_2300[field_2301][locals]
^return[]
$field_2302[/../field_2303/IN]
$field_2304[/../field_2303/TestType_2305]

$field_2306[^hash::sql{
	SELECT
		f.id, f.id, f.field_2141, f.field_2139, f.field_2140, TestType_2307(TestType_2308,f.field_2139,f.field_2140) AS field_690
	FROM
		field_2129 AS f,
		field_1785 AS r
	WHERE
# Тестовый комментарий
		r.uuid = f.field_2130
		AND r.field_2132 not in ('field_2314') ^rem{Тестовый комментарий: TestType_2315 field_2316 field_2317 field_2318 field_104 field_2319}
		^if(!def $field_2301){
			AND f.field_2139 >= 'field_2309'
		}
		AND r.field_2320 = 0
		AND f.field_2144 = 'field_2321'
		AND f.field_2147 is NOT NULL
		AND f.field_2322 is NULL
		AND TestType_2307(TestType_2308,f.field_2139,f.field_2140) >= 1252
		AND (
			r.field_2269 > 0
			OR r.id in (SELECT field_2159 FROM field_2182 WHERE field_2190 > 0)
		)
	ORDER BY f.field_2139 ^if(def $field_2301){DESC}
}]



$field_2323(1276)
$field_2324[^self.field_2325[]]
$field_2326($field_2324.field_607)

^field_2306.foreach[;v]{
	$v.src[/files/^v.id.mid(0;1)/${v.id}.$v.field_2141]
	$field_2327(^math:ceiling($v.field_690 / 60))
	^if($field_2326 + $field_2327 < $field_2323 && -f $v.src){
		^file:copy[$v.src;$field_2302/${v.id}.$v.field_2141]
		^field_2326.inc($field_2327)
		^void:sql{update field_2129 set field_2322 = now() where id = '$v.id'}
	}
}

$field_2328[^file:list[$field_2302]]
$field_2329[^file:list[$field_2304]]
^field_2328.menu{
	$id[^file:justname[$field_2328.name]]
	$field_2330[^field_2329.select(^field_2329.name.pos[${id}.] == 0 || ^field_2329.name.pos[${id}field_600] == 0)]
	^if($field_2330){
		^file:delete[$field_2302/$field_2328.name]
		^void:sql{update field_2129 set field_2331 = now() where id = '$id'}
	}
}

^if(!def $field_2301 && $field_2324.field_2332 && $field_2326 < $field_2323){
	^self.field_2300[1]
}


@field_2325[][locals]
^rem{Тестовый комментарий: 
	# field_104 9 field_120 8 field_2333 field_2334 field_2335
	$now[^date::now[]]

	$field_1791[^date::create($now.year;$now.month;9)]
	$field_1792[^date::create($now.year;$now.month + 1;8;23;59;59)]
	^if($now.day < 9){
		^field_1791.roll[month](-1)
		^field_1792.roll[month](-1)
	}
}

$now[^date::now[]]
$field_1791[^date::create($now.year;$now.month;1)]
$field_1792[^date::create($now.year;$now.month;^now.last-day[];23;59;59)]


$field_2336[^hash::sql{SELECT date FROM field_1975.field_2336 WHERE date >= '^now.sql-string[date]' AND date <= '^field_1792.sql-string[date]' AND type > 0}]
$field_2337[^date::create[$field_1792]]
$field_2338(0)
^while($field_2338 < 2){
	^if(!^field_2336.contains[^field_2337.sql-string[date]]){
		^field_2338.inc[]
	}
	^break($field_2338 >= 2)
	^field_2337.roll[day](-1)
}

$result[
	$.field_1791[$field_1791]
	$.field_1792[$field_1792]
	$.field_2337[$field_2337]
	$.field_2332($field_2337 < $field_1792 && ^field_2337.sql-string[date] eq ^now.sql-string[date])
	$.field_607(^int:sql{
		SELECT
			SUM(TestType_2339(TestType_2307(TestType_2308,field_2139,field_2140) / 60))
		FROM
			field_2129
		WHERE
			field_2322 >= '^field_1791.sql-string[]'
			and field_2322 <= '^field_1792.sql-string[]'
	})
]



@field_2340[][locals]
$list[^table::sql{
	SELECT
		r.field_2132, f.id
	FROM
		field_1785 AS r,
		field_2129 AS f
	WHERE
		r.field_2341 IS NULL
		AND f.field_2130 = r.uuid
		AND f.field_2342 = 0
		/* Тестовый комментарий: AND f.field_2331 IS NOT NULL*/
		AND f.field_2343 is not null
	GROUP BY r.field_2132
	ORDER BY f.field_2139 DESC
	LIMIT 1004
}]

$field_2344(^form:limit.int(30) * 1277 * 1277)
^list.menu{
	^break(!^field_2097[])
# $size(^self.field_2345[$list.field_2132]) Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
	$field_2346[https://field_2349.field_2066.field_1859.field_1205/field_50/field_2348/?id=$list.id]
	^try{
		$json[^self.field_2350[$field_2346]]
		^void:sql{update field_1785 set field_2341 = '$json.field_2351' where field_2132 = '$list.field_2132'}
	}{
		^field_44[
			$.field_24[$field_2346]
			$.field_46[$field_46]
		]
		$field_46.field_348(1)
# Тестовый комментарий
	}
}

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# $result($info.size) Тестовый комментарий

@field_2350[field_24;field_2353][locals]
$field_24[^taint[as-is][$field_24]]
$f[^curl:load[
	$.field_24[$field_24]
	$.field_49[field_56]
	$.field_51[field_57#field_58]
	$.field_39(1120)
	$.field_38(0)
]]
^if(def $field_2353){
	$result[$f]
}{
	$result[^json:parse[^taint[as-is][$f.text]]]
}

@TestType_2354[][locals]
$list[^field_2350[https://test.com]]
^if(!$list){^return[]}

$field_403[^hash::sql{select id, field_2343 from field_2129 WHERE id in (^list.foreach[id;]{'$id'}[,])}[$.type[string]]]

^list.foreach[id;v]{
	^break(!^field_2097[])
	^if(^field_403.contains[$id] && !def $field_403.[$id] && ^v.field_2355.pos[http] == 0 && ^v.field_2356.pos[http] == 0){
# Тестовый комментарий
		$field_2358[^field_2350[$v.field_2356;1]]
		$uid[^math:uuid[]]
# Тестовый комментарий
		^field_2358.text.save[/files/json/field_2360/^uid.mid(0;1)/${uid}.json.p]
		^void:sql{update field_2129 set field_2343 = '$uid' where id = '$id'}
	}
}


@field_2113[][locals]
$list[^table::sql{
	SELECT
		r.id, r.field_2269,
		m.field_2175, p.field_697
	FROM
		field_1785 AS r
		LEFT JOIN field_2182 AS m ON m.field_2159 = r.id AND m.field_2176 = 1
		LEFT JOIN field_1975.field_1805 AS p ON p.field_674 = m.field_2175
	WHERE
		r.field_2361 is null
	LIMIT 1003
}]
^if(!$list){^return[]}
^use[field_1961.p]
$field_756[$field_1961:TestType_1976]
^connect[$TestType_2362.field_2363]{
	$field_2273[^hash::sql{select id, field_2364 from field_2273 where id in (^list.menu{$list.field_2269}[,])}]
}
$field_2365(0)
^list.menu{
	^break(!^field_2097[])
	$field_1907[0]
	$field_2366[]
	^if($list.field_2269){
		$field_2364($field_2273.[$list.field_2269].field_2364)
		^if($field_2364){
			^field_756.foreach[;v]{
				^if($v.field_1980 == $field_2364){
					$field_1907[$v.id]
					^break[]
				}
			}
		}
	}

	^if(!$field_1907 && $list.field_697){
		^connect[$TestType_2362.field_2367]{
			$field_2368[^field_1961:field_2010[$list.field_697]]
			^if($field_2368){
				$field_1907[$field_2368.id]
				$field_2366[$field_2368.name]
			}
		}
	}

	^if($field_1907){
		^field_756.foreach[;v]{
			^if($v.id eq $field_1907){
				$field_2366[$v.name]
				^break[]
			}
		}
	}
	^if(!$field_1907 || !def $field_2366){
		$field_1907[0]
		$field_2366[TestType_2369 field_2370]
		^field_2365.inc[]
	}
	^void:sql{update field_1785 set field_2361 = '$field_1907', field_2371 = '$field_2366' where id = $list.id}
}


@field_2114[][locals]
$field_2372[^table::sql{
	SELECT
		field_2132
	FROM
		field_1785
	WHERE
		field_2320 = 0
		AND field_2373 = 0
		AND field_2177 = 0
		AND field_2136 <= field_2157(now(), field_2151 5 hour)
		AND id in (select field_2159 from field_2182 where field_2175 = 'field_2374')
}]
^if(!$field_2372){^return[]}
$list[^get_items[
	$.field_2375(true)
	$.sql[field_2132 in (^field_2372.menu{'$field_2372.field_2132'}[,])]
	$.limit(1010)
	$.offset(0)
]]
$now[^date::now[]]
$f[field_2376,field_2377,field_2378]
$f[^f.split[,]]
^list.list.foreach[;item]{
	^item.items.foreach[;v]{
		^v.files.foreach[;field_2062]{
			$src[^field_2379[${field_2062.id}.$field_2062.field_2141;1]]
			^if(-f $src){
				^file:delete[$src]
			}
			^f.menu{
				$src[$field_2062.[$f.field_759]]
				^if(-f $src){^file:delete[$src]}
			}
		}
	}
	^void:sql{update field_1785 set field_2320 = 1, field_2380 = 'field_2374 ^now.sql-string[]' where id = $item.id}
}

@field_2105[][locals]
$field_1757[^field_1757::create[]]

# Тестовый комментарий

$field_2384[^date::now[]]
^field_2384.roll[day](-10)
$data[^hash::create[]]
^try{
	$data[^field_1757.field_283[field_2385/field_1785?field_186=1004&field_2384=^taint[uri][^field_2384.iso-string[]]]]
}{
	$field_46.field_348(1)
}
^if(!$data){
	^sleep(1)
	$data[^field_1757.field_283[field_2385/field_1785?field_186=1004&field_2384=^taint[uri][^field_2384.iso-string[]]]]
}
^if(def $form:field_2386){^field_44[$data]}
^use[/field_2387.p]

$field_2388[^table::create{id	field_2389}]

$field_2390[^hash::create[]]
^data.field_1785.foreach[;v]{
	^if(!^field_2097[]){^return[]}
	^if($v.field_690 == 18){
		^field_2388.append{$v.field_661	$v.field_1789}
	}
	^continue(!$v.size || $v.field_690 < 30)
	$field_2391(false)

# Тестовый комментарий
# Тестовый комментарий

	^if(^MAIN:TestType_2393.contains[$v.field_1789]){
		$v.field_1789[$MAIN:TestType_2393.[$v.field_1789]]
	}

	$t[^field_2394[$v.title]]
	$dt[^field_2137[$v.field_2395]]
	$field_1791[^date::create[$dt]] $field_1791[^date::create($field_1791 - 1/24/60 * 60)]
	$field_1792[^date::create[$dt]] $field_1792[^date::create($field_1792 + 1/24/60 * 60)]
	^connect[$TestType_2362.field_2367]{
		$item[^table::sql{SELECT id, field_2164, name FROM field_2162 WHERE field_2164 = '$v.field_1789' AND field_2396 is null}]
		^if(!$item){
			$item[^table::sql{SELECT id, field_2164, name FROM field_2162 WHERE field_2164 = '$v.field_1789'}]
		}
	}
	
	$field_2159[$item.field_2164]
	$field_2397[$item.name]
	
	^if(!$item){
		$field_47[^TestApi:field_47[https://www.field_1758.field_1205/field_47/field_50/?field_786=field_1971&field_2179=$v.field_1789]]
		^field_130[
			$.field_2398[https://www.field_1758.field_1205/field_47/field_50/?field_786=field_1971&field_2179=$v.field_1789]
			$.field_47[$field_47]
		]
		^if($field_47 && $field_47.[$v.field_1789]){
			$field_47[$field_47.[$v.field_1789]]
			$field_2159[$v.field_1789]
			$field_2397[$field_47.field_1865 $field_47.field_1866]
		}
	}


	^if(!def $field_2159){
		^field_130[
			$.[field_687:!field_2159][
				$.v[$v]
				$.field_47[$field_47]
				$.item[$item]
				$.field_1791[$field_1791]
				$.field_1792[$field_1792]
			]
		]
	}
	^if(!def $field_2159){
		^field_130[
			$.field_2399[$v]
		]
		^continue[]
	}
	^field_130[$v.title - $field_2159]
	$field_2400[$v.title]
	
	
	$md5[^math:md5[$v.field_661]]
	$src[/files/^md5.left(1)/${md5}.field_2401]
	$field_2148[^date::now[]]
	^if(!-f $src){
		$f[^field_1757.field_1782[$v.field_661]]
		^f.save[binary;$src]
		^field_2098[$field_2159 ($field_2400) load field_1605 $src]
		$field_2391(true)
	}
	$field_1791[^date::create[$dt]]
	$field_1792[^date::create($field_1791 + 1/24/60/60 * $v.field_690)]
	$field_1791[^field_1791.sql-string[]]
	$field_1792[^field_1792.sql-string[]]
	$field_690(^math:round($v.field_690 / 60))
	^if(!^int:sql{select count(*) from field_2129 where id = '$md5'}){
		^void:sql{insert into field_2129 set
			id = '$md5',
			field_2130 = '$v.field_661',
			field_2139 = '$field_1791',
			field_2140 = '$field_1792',
			field_2141 = 'field_2401',
			field_2142 = '$v.size',
			field_2148 = '^field_2148.sql-string[]',
			field_2147 = now()
		}
		^if(!^int:sql{select count(*) from field_1785 where uuid = '$v.field_661'}){
			^void:sql{insert into field_1785 set
				field_2132 = '^self.field_2133[]',
				uuid = '$v.field_661',
				id = '$field_2159',
				field_2135 = '$field_2397',
				field_2136 = '$field_1791',
				field_690 = $field_690
			}
		}
	}
	$field_2402[^math:md5[$v.field_661]]
	$field_2403(false)
	$field_2404[/files/json/field_2360/^field_2402.left(1)/${field_2402}.json.p]
	^if(!-f $field_2404){
		$field_2392[^hash::create[]]
		^try{
			$field_2392[^field_1757.field_283[field_1785/$v.field_661/field_2392]]
		}{
			^if(def $form:field_2405){
				^field_130[
					$.field_687[
						$.field_24[https://field_1758.field_1797.field_1205/field_50/field_1785/$v.field_661/field_2392]
						$.field_46[$field_46]
					]
				]
			}
			$field_46.field_348(1)
		}

		^if($field_2392.status eq 'field_2406'){
			$field_2092[^json:string[$field_2392]]
			^field_2092.save[$field_2404]
			^field_2098[$field_2159 ($field_2400) load field_2407 $field_2404]
# Тестовый комментарий
# $field_2403(true) Тестовый комментарий
		}{
			^if(def $form:field_2405){
				$field_2390.[^field_2390._count[]][
					$.field_24[https://field_1758.field_1797.field_1205/field_50/field_1785/$v.field_661/field_2392]
					$.[field_2392][$field_2392]
				]
			}
		}
	}

	$field_2415(false)

	$field_2416[/files/json/field_2417/^field_2402.left(1)/${field_2402}.json.p]
	^if(-f $field_2404){
		^if(!-f $field_2416){
			$field_2189[^field_1757.field_283[field_1785/$v.field_661/field_2189]]
			^if($field_2189.status eq 'field_688'){
				$field_2092[^json:string[$field_2189]]
				^field_2092.save[$field_2416]
				^field_2098[$field_2159 ($field_2400) load field_2189 $field_2416]
			}
		}
	}
	^if(-f $field_2404 && -f $field_2416){
		$field_1791[^date::create[$dt]]
		$field_2418[^date::now[]]
		^rem{Тестовый комментарий: field_2419 field_2237 24 field_2420}
		$field_2418[^date::create($field_2418 - 1/24 * 24)]
		$field_2415($field_2418 > $field_1791)
	}

	^if($field_2415 && ^field_2397.pos[field_2421] > -1){
		$field_2415(false)
	}

	^if($field_2415){
		^field_2388.append{$v.field_661	$v.field_1789}
	}
}
# Тестовый комментарий


$field_2422[^hash::create[]]
^if($env:REMOTE_ADDR eq 'test_address'){
	^field_44[
		$.[field_2388 (^field_2388.count[])][$field_2388]
		$.data[$data]
	]
}{
	^field_2388.menu{
		^field_2098[TestType_2423: $field_2388.id, $field_2388.field_2389]
		^connect[$TestType_2362.field_2367]{
			$field_2424[^string:sql{SELECT field_2424 FROM field_2162 WHERE field_2164 = '$field_2388.field_2389' AND field_2396 is null AND dt < now() ORDER BY id desc limit 1}[$.field_408[]]]
		}
		^if(def $field_2424){
			$field_2425[^field_1757.delete[field_1796/$field_1757.field_1760/$field_2424]]
		}
		$dt[^date::now[]]
		$field_2426[^field_1757.update[TestType_2427/$field_2388.field_2389;$.field_2428[^dt.iso-string[]]]]
		$field_2429[^field_1757.delete[field_1785/$field_2388.id]]
		$field_2422.[$field_2388.id][$field_2429]
	}
}

^if(def $form:field_2405){
	^field_44[
		$.[field_1843: field_2388 (^field_2388.count[])][$field_2388]
		$.field_2422[$field_2422]
		$.field_2390[$field_2390]
		$.data[$data]
	]
}


@field_2394[text][locals]
$text[^text.match[\s+][g]{}]
^try{
	$text[^text.lower[]]
}{
	$field_46.field_348(1)
}
$result[$text]


@field_2430[m;field_111][locals]
$result[^hash::create[]]
^m.items.foreach[;v]{
	^v.files.foreach[;field_2062]{
		^if($field_2062.field_2431){
			$json[^file::load[text;$field_2062.sourcePath]]
			$json[^json:parse[^taint[as-is][$json.text]]]
			$field_2432[$json.field_98.field_98]
			^if(def $field_2432){
				$result[$json]
				^return[$result]
			}
		}
	}
}


@field_2230[m;field_111][locals]
$result[]
$json[^field_2430[$m;$field_111]]
$field_2432[$json.field_98.field_98]
^if(def $field_2432){
	$result[^field_2433[$field_2432;$field_111]]
}

@field_2434[m;field_111][locals]
$result[]
$json[^field_2430[$m;$field_111]]
$field_2432[$json.field_98.field_2435]
^if(def $field_2432){
	$result[^field_2433[$field_2432;$field_111]]
}


@field_2119[]
$list[^hash::sql{
	SELECT
		field_2132, field_2135, field_2136, field_2211, id, field_2436, field_2437, field_2438
	FROM
		field_1785
	WHERE
		field_2439 >= TestType_2149(TestType_2150(), field_2151 48 hour)
		AND field_2211 is not null
# Тестовый комментарий
# Тестовый комментарий
		AND (field_2437 is null OR field_2438 = 1)
		AND NOT EXISTS (
			SELECT 1
			FROM field_2129 AS field_2441
			WHERE
				field_2441.field_2130 = field_1785.uuid
				AND field_2441.field_2442 IN (4, 5, 6)
		)
		AND field_2320 = 0
		AND field_2132 <> 'field_2443' ^rem{Тестовый комментарий: field_1991}
		AND field_2154 = 0
}]
^if(!$list){^return[]}

$data[^get_items[
	$.sql[r.field_2132 in (^list.foreach[k;]{'$k'}[,])]
	$.limit(1003)
	$.offset(0)
]]

$field_87[^hash::create[]]
^data.list.foreach[;v]{
	^break(!^field_2097[])
	$main[$list.[$v.field_2132]]
	^continue(!$main)
	$field_2229[^field_2230[$v]]
	^continue(!def $field_2229)
	$field_2444[]
	$field_2445[]
	^if($main.field_2438 && def $main.field_2437){
		$field_2446[^hash::create[$v.users]]
		^if($v.field_2447){
			^v.field_2447.foreach[field_2448;field_2449]{
				$field_2446.[field_2450$field_2448][^hash::create[$field_2449]]
			}
		}
		$field_2451[^date::create[$main.field_2437]]
		^field_2446.foreach[;field_2449]{
			$field_2449.field_2452(def $field_2449.field_2453 && ^date::create[$field_2449.field_2453] > $field_2451)
		}
		^field_2446.sort[;field_2449]($field_2449.id)
		$field_693[TestType_2454: TestType_2455 field_2456 «^main.field_2135.trim[]»]
		$html[TestType_2457 field_114 field_64, field_2458 field_1211 field_2459 field_2460 field_2461 field_2462.]
		$html[$html<br /><br /><a href="https://reports.field_1859.field_1205/item/$v.field_2132">https://reports.field_1859.field_1205/item/$v.field_2132</a>]

		$style[style="background:#field_2463"]
		$field_2464[^field_2446.foreach[;field_2449]{<a href="$field_2449.href"><span^if($field_2449.field_2452){ $style}>$field_2449.name</span></a>}[, ]]
		$html[$html<br />^#0ATestType_2465: $field_2464]
		$field_2445[$html]
		^if(def $field_2466){
			$field_2445[$field_2445<br /><br />$field_2466]
		}
		$html[$html<br /><br />$field_2229]
	}{
		$html[<a href="https://reports.field_1859.field_1205/item/$v.field_2132">https://reports.field_1859.field_1205/item/$v.field_2132</a>]
		$html[$html<br />^#0ATestType_2465: $v.field_2464]
		$field_2445[$html]
		^if(def $field_2466){
			$field_2445[$field_2445<br /><br />$field_2466]
		}
		$html[$html<br /><br />$field_2229]
		$field_693[TestType_2455 field_2456 «^main.field_2135.trim[]»]
	}
	$field_2444[$field_693 (field_2467 field_2468)]

	$field_24[https://reports.field_1859.field_1205/item/$v.field_2132]
	$html[$html<br /><br />TestType_2469 field_2470 field_2471 field_64: <a href="$field_24/?field_2472=1">TestType_2473, field_1216 field_2474</a> / <a href="$field_24/?field_2472=-1">TestType_2475, field_93 field_2476</a>]

	$field_2477[^table::sql{
		SELECT
			p.field_1874, s.value, m.field_2176, p.field_697, p.field_674
		FROM
			field_2182 AS m,
			field_1975.field_1805 AS p
			LEFT JOIN field_1975.field_2478 AS s ON s.field_697 = p.field_697 AND s.name = 'field_2479'
		WHERE
			m.field_2159 = $v.id
			AND m.field_2175 = p.field_674
			AND (s.value is null OR s.value = 1)
			AND p.field_1874 is not null AND p.field_1874 <> ''
			AND p.field_2003 = 0
	}]
	^if($field_2477){
		$field_192[^field_2477.select($field_2477.field_2176)]
		$field_2480[]
		^if($field_192){
			^connect[$TestType_2362.field_2367]{
				$field_2481[^field_1961:field_2010[$field_192.field_697]]
				^if($field_2481){
					$field_2482[^field_1961:field_1997[$field_2481.id]]
					^if($field_2482.field_697 ne $field_192.field_697){
						$field_2480[$field_2482.field_1874]
					}
				}
			}
		}
		^rem{Тестовый комментарий: field_2483 field_114 5 field_2484}
		^if(def $field_2466 && 0){
			$field_2485[
				$.field_2486[]
				$.field_1977[]
				$.field_2487[]
				$.field_2488[]
				$.field_1991[]
			]
			$field_2489[^field_2477.select(^field_2485.contains[$field_2477.field_674])]
			^if($field_2489){
				$field_87.[^field_87._count[]][
					$.title[^main.field_2135.trim[]]
					$.field_693[$field_2444]
					$.html[$field_2445]
					$.field_1875[^field_2489.menu{$field_2489.field_1874}[, ]]
					^if(!^field_2489.locate[field_674;field_1991]){
						$.field_2480[test@example.com]
					}
					$.field_2132[$v.field_2132]
				]
			}
		}
		$field_87.[^field_87._count[]][
			$.title[^main.field_2135.trim[]]
			$.field_693[$field_693]
			$.html[$html]
			$.field_2480[$field_2480]
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
			$.field_1875[^field_2477.menu{$field_2477.field_1874}[, ]]
			$.field_2132[$v.field_2132]
		]
	}
}

^field_87.foreach[;v]{
	^mail:send[
		$.from[test@example.com]
		$.field_407[$v.field_1875]
		$.field_693[$v.field_693]
		^if(def $v.field_2480){$.field_2480[$v.field_2480]}
		^if(def $v.field_2490){$.field_2490[$v.field_2490]}
		$.html[
			$.value{^v.html.base64[]}
			$.field_2491[base64]
		]
	]
	^void:sql{update field_1785 set field_2437 = now(), field_2438 = 0 where field_2132 = '$v.field_2132'}
}

@field_2115[][locals]
$now[^date::now[]]
^if($now.minute >= 10){^return[]}

$limit(1004)
$offset(0)

$list[^get_items[
	$.sql[r.field_2136 >= field_2157(now(), field_2151 10 day)]
	$.limit($limit)
	$.offset($offset)
]]
^use[field_2492.p]
^field_2493[$list.list]
^if($now.hour >= 2){^field_2494[]}

^use[field_2495/auto.p]
^field_2496[]


@field_2116[][locals]
$field_2497[^hash::sql{
	SELECT
		uid, uid
	FROM
		field_2498
	WHERE
		field_2499 IS NULL
		AND field_2453 > TestType_2149(TestType_2150(), field_2151 5 day)
	ORDER BY field_2453
}]
^field_2497.foreach[uid;]{
	$data[^TestApi:field_53[https://field_2500.field_2066.field_1859.field_1205/field_2501/$uid]]
	^continue($data.status ne 'field_2131')
	$field_2502[^data.field_2501.trim[]]
	^continue(!def $field_2502)
	^void:sql{update field_1785 set field_2207 = '$data.field_2501' where field_2132 = '$uid'}
	^void:sql{update field_2498 SET field_2499 = TestType_2150() WHERE uid = '$uid'}
}


$field_1899[^TestType_1854.field_33[field_786=field_2214&field_1907=14,16,17&status=open]]
# Тестовый комментарий

$field_2179[^table::sql{
	SELECT
		r.field_2208, r.field_2132, m.field_2205
	FROM
		field_1785 AS r,
		field_2182 AS m
	WHERE
		r.field_2207 is null
		AND r.field_2211 is not null
		AND r.id = m.field_2159
		AND m.field_2209 > 0
		AND r.field_2136 >= field_2157(now(), field_2151 20 day)
		AND m.field_2205 in (^field_1899.foreach[id;]{$id}[,])
	GROUP BY r.field_2208
}]
^if(!$field_2179){^return[]}
$field_2504[^field_2179.hash[field_2208]]

$list[^get_items[
	$.sql[r.field_2132 in (^field_2179.menu{'$field_2179.field_2132'}[,])]
	$.limit(1254)
	$.field_2375(1)
	$.offset(0)
]]
$now[^date::now[]]
^list.list.foreach[;v]{
	^continue(!^field_2097[] || ^int:sql{select count(*) from field_2498 WHERE uid = '$v.field_2132'})
	^v.items.foreach[;field_2062]{
		^field_2062.files.foreach[;field_2185]{
			^if($field_2185.field_2431){
				$json[^file::load[text;$field_2185.sourcePath]]
                $json[^json:parse[^taint[as-is][$json.text]]]
                $field_2505[$json.field_98.field_98]
				$field_698[$field_2504.[$v.field_2208].field_2205]
				^continue(!$field_698 || !def $field_2505)

				$json[^field_2506[$field_698]]
				$json.text[$field_2505]
				$json.uid[$v.field_2132]

				$json[^field_30:string[$json]]

				$MAIN:TestType_55(1278)
				$field_687(false)
				^try{
					$data[^TestApi:field_53[https://test.com;;$json]]
				}{
					$field_687(true)
					$now[^date::now[]]
					$field_2507[
						$.[MAIN:TestType_59][$MAIN:TestType_59]
						$.json[$json]
						$.field_46[$field_46]
					]
					$field_2508[^json:string[$field_2507]]
					^field_2508.save[field_2509.json.p]
					^field_44[$field_2507]
					$field_46.field_348($now.minute >= 10 && !def $env:REMOTE_ADDR)
				}
				^continue($field_687)
				^void:sql{INSERT INTO field_2498 SET uid = '$v.field_2132', status = '$data.status'}
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
			}
		}
	}
}

@field_2506[field_698][locals]
$field_1891[^TestType_1854.field_33[field_786=field_1939&id=$field_698]]
$field_2511[
	$.type[^hash::create[]]
	$.field_2512[^hash::create[]]
	$.field_2513[^hash::create[]]
	$.field_2514[^hash::create[]]
	$.field_2515[^if(def $field_1891.field_1880.field_2515){$field_1891.field_1880.field_2515;}]
]
^field_1891.field_2516.foreach[;type]{
	$field_2511.type.[^field_2511.type._count[]][$type]
}
^field_1891.field_2512.foreach[;v]{
	$field_2511.field_2512.[^field_2511.field_2512._count[]][$v.title]
}
^field_1891.field_2513.foreach[;v]{
	$field_2511.field_2513.[^field_2511.field_2513._count[]][$v.title]
}
^if($field_1891.field_1880 && $field_1891.field_1880.field_2514){
	^field_1891.field_1880.field_2514.foreach[;v]{
		$field_2511.field_2514.[^field_2511.field_2514._count[]][$v.name]
	}
}

$json[
	$.field_2517[$field_1891.field_192.name]
	$.field_2180[$field_1891.field_1805.name]
	$.field_698($field_698)
	$.field_2511[$field_2511]
]


$result[$json]

@field_2117[][locals]
^field_2110[
	$.field_2189(true)
]

@field_2118[][locals]
$list[^table::sql{
	SELECT
		field_2208, field_2132, field_2207, field_2263
	FROM
		field_1785
	WHERE
		field_2263 > 0
		AND locate('TestType_2254 field_2259, field_2260', field_2207) > 0
		AND field_2518 IS NULL
		AND (
			field_2215 >= field_2157(now(), field_2151 1 day)
			OR field_2208 = 1279
		)
}]

$TestType_1854[^TestType_1854::create[]]
^list.menu{
	$a[^TestType_1854.field_33[field_786=field_2242&id=$list.field_2263]]
	$a[^a.at[first]]
	^if(!$a.field_698 || $a.field_693 eq 'TestType_2254 field_116 field_2255 field_2256: field_1209 field_2253'){
		^void:sql{update field_1785 set field_2518 = now() where field_2208 = $list.field_2208}
		^continue[]
	}
	$field_2257[]
	$field_693[]
	$field_2258[^list.field_2207.match[TestType_2254\s+field_2259,\s+field_2260\s+(\d+)\s+field_1214\s+(\d+)\s+field_2261][i]{
		$field_2257($match.1)
		$field_693[TestType_2254 field_116 field_2255 field_2256: field_2260 ${match.1} field_1214 ${match.2} field_2262]
	}]
	^if(!def $field_2257){
		^throw[;!field_2257, field_698: $a.field_698]
	}
	$field_1891[^TestType_1854.field_33[field_786=field_1939&id=$a.field_698]]
	^if(!$field_1891){
		^void:sql{update field_1785 set field_2518 = now() where field_2208 = $list.field_2208}
        ^continue[]
	}
	$field_2247[^list.field_2207.match[\n][g]{<br />}]
	$field_24[https://reports.field_1859.field_1205/item/$list.field_2132]
	$html[TestType_2519: <a href="https://field_848.field_1859.field_1205/field_1891/$field_1891.id">$field_1891.title</a><br />TestType_2246: <a href="$field_24">$field_24</a><br /><br />$field_2247]
	^mail:send[
		$.from[test@example.com]
		$.field_407[$field_1891.field_192.field_1874]
		$.field_693[$field_693]
		$.field_2480[test@example.com]
		$.field_2490[test@example.com]
		$.html[
			$.value{^html.base64[]}
			$.field_2491[base64]
		]
	]
	^void:sql{update field_1785 set field_2518 = now() where field_2208 = $list.field_2208}
}

@field_2106[][locals]
$field_2520[^date::now[]]
^field_2520.roll[day](-20)
$field_1757[^field_1757::create[]]
$data[^field_1757.field_283[field_2385/field_1785?field_186=1004&field_2521=^taint[uri][^field_2520.iso-string[]]]]
$field_87[^table::create{dt	title	field_661}]
$field_2522[^date::now[]]
^field_2522.roll[month](-1)
^data.field_1785.foreach[;v]{
	$dt[^date::create[$v.field_2395]]
	^if($dt > $field_2522){
		^continue[]
	}
	^field_87.append{$v.title	^dt.sql-string[]	$v.field_661}
}

$field_2523[^hash::create[]]
^field_87.menu{
	$field_2429[^field_1757.delete[field_1785/$field_87.field_661]]
	$field_2523.[$field_87.field_661][$field_2429]
}

^if(def $form:field_2524){^field_44[$.field_2525[$field_2522]$.[field_87 (^field_87.count[]][$field_87]$.[field_1785 (^data.field_1785._count[])][$data]$.field_2523[$field_2523]]}


@TestType_2526[][locals]
$field_2179[^table::sql{
		SELECT
			r.field_2208, r.field_2132, m.field_2205, m.field_2209
		FROM
			field_1785 AS r,
			field_2182 AS m
		WHERE
			r.field_2211 is not null
			AND r.id = m.field_2159
# Тестовый комментарий
# Тестовый комментарий
			AND r.field_2177 = 0
			AND r.field_2136 >= field_2157(now(), field_2151 2 day)
			AND r.field_2527 IS NULL
			AND r.field_690 >= 5
		GROUP BY r.field_2208
}]
^if(!$field_2179){^return[]}
^field_2098[field_2528: ^field_2179.count[]]
# Тестовый комментарий

$list[^get_items[
	$.sql[r.field_2132 in (^field_2179.menu{'$field_2179.field_2132'}[,])]
	$.limit(1254)
	$.field_2375(1)
	$.offset(0)
]]


^list.list.foreach[;v]{
	^continue(!$v.field_2529 || !^field_2097[])
	$field_2530[$v.field_2132]
	^v.items.foreach[;field_2062]{
		^field_2062.files.foreach[;field_2185]{
# Тестовый комментарий
			^if($field_2185.field_2531 && (-f '$field_2185.sourcePath')){
				^field_2098[field_43: $field_2530]
				$field_2532[^TestType_2533::create[$field_2185;
					$.field_2534(true)
				]]
				$field_2505[^field_2532.field_2535[]]
				^if(!def $field_2505){
					^field_2098[!def field_2505]
				}
				^continue(!def $field_2505)
# Тестовый комментарий
# Тестовый комментарий

				$json[
					$.field_698($field_698)
					$.field_2392[$field_2505]
				]
				$json[^field_30:string[$json]]
				$field_687(false)
				$field_2536[$.x[?]]
				^try{
					$data[^TestApi:field_53[https://test.com;;$json]]
				}{
					$field_687(true)
					$now[^date::now[]]
					^if(def $form:field_2537){
						^field_44[
							$.field_2538[
								$.field_24[https://test.com]
								$.json[$json]
								$.field_46[$field_46]
								$.[MAIN:TestType_59][$MAIN:TestType_59]
							]
						]
					}
					$field_46.field_348($env:REMOTE_ADDR ne 'test_address' && $now.minute >= 10 && !def $form:field_2537)
					^field_130[$.field_46[$field_46]]
					$field_2536[^hash::create[$field_46]]
				}
				^field_2098[field_129: $field_2530^if($field_687){ (field_687)^json:string[$field_2536]}]
				^continue($field_687)
				^void:sql{
					UPDATE
						field_1785
					SET
						field_2527 = TestType_2150(),
						field_2436 = '^taint[sql][$data.field_2539]',
						field_2540 = '$data.field_2541',
						field_2542 = '$data.field_2543'
					               WHERE field_2132 = '$field_2530'
				}
			}
		}
	}
}
^field_44[!]



@field_2109[][locals]
$field_2151[10 hour]
^if(def $form:field_2544){
	$field_2151[10 day]
}

$list[^table::sql{
	SELECT
		field_571.field_2159, field_571.field_697, field_571.field_2165, field_571.field_2190,
		m.field_2164, m.field_2155,
		p.field_674
	FROM
		field_1975.field_2169 AS field_571
			LEFT JOIN field_1975.field_1805 AS p ON p.field_697 = field_571.field_697,
		field_1975.field_2162 AS m
	WHERE
		field_571.field_2159 = m.id
		AND (m.field_2164 IS NOT NULL OR m.field_2155 IS NOT NULL)
		AND m.field_2396 IS NULL
		AND m.field_1792 < field_2157(now(), field_2151 2 hour)
		AND m.field_2453 > field_2157(now(), field_2151 $field_2151)
}]
^if(!$list){^return[]}
$field_2179[^hash::create[]]
^list.menu{
	$field_2179.[^if(def $list.field_2164){$list.field_2164;$list.field_2155}][]
}
$field_2545[^table::sql{
	SELECT
		field_2159, field_2175, field_2190, field_2165
	FROM
		field_2182
	WHERE
		field_2159 in (^field_2179.foreach[field_2159;]{'$field_2159'}[,])
}]
$add[^hash::create[]]

$field_2546[^hash::create[]]
^list.menu{
	$field_2159[^if(def $list.field_2164){$list.field_2164;$list.field_2155}]
	^continue(^field_2546.contains[$field_2159])
	$field_2546.[$field_2159][]

	$field_1975[^list.select($list.field_2164 eq $field_2159 || $list.field_2155 eq $field_2159)]
	$field_1971[^field_2545.select($field_2545.field_2159 eq $field_2159)]
	^continue(!$field_1971)

	$field_2547[^hash::create[]]
	^field_1975.menu{
		^if(def $field_1975.field_674){
			$field_2548[^field_1971.select($field_1971.field_2175 eq $field_1975.field_674)]
			^if(!$field_2548){
				$field_2547.[^field_2547._count[]][
					$.field_2159[$field_2159]
					$.field_2175[$field_1975.field_674]
				]
			}
		}{
			$field_2549(true)
			^if($field_1975.field_2190){
				$field_2549[^field_1971.select($field_1971.field_2190 eq $field_1975.field_2190)]
			}(def $field_1975.field_2165){
				$field_2549[^field_1971.select($field_1971.field_2165 eq $field_1975.field_2165)]
			}
			^if(!$field_2549){
				$field_2547.[^field_2547._count[]][
					$.field_2159[$field_2159]
					^if($field_1975.field_2190){
						$.field_2190[$field_1975.field_2190]
					}{
						$.field_2165[$field_1975.field_2165]
					}
				]
			}
		}
	}

	^if($field_2547){
		^field_2547.foreach[;v]{
			$add.[^add._count[]][$v]
		}
	}
}

^add.foreach[;data]{
	^void:sql{
		INSERT INTO
			field_2182
		SET
			^data.foreach[k;v]{$k = '$v'}[,]
	}
}


@field_2107[field_2550][locals]
$list[^hash::create[]]
^if(!def $field_2550){
	$list[^field_2085[https://test.com]]
}
$data[^hash::sql{
	SELECT
		f.id, f.id AS field_2146, f.field_2442,
		r.field_2136, r.field_2132, r.id AS field_2551, r.field_2135, r.field_690, r.field_2211, r.field_2156
	FROM
		field_2129 AS f,
		field_1785 AS r
	WHERE
		f.field_2130 = r.uuid
		^if(def $field_2550){
			AND f.field_2442 = ^field_2550.int(0)
		}($env:REMOTE_ADDR eq 'test_address'){
			AND f.id = 'field_2552'
		}
		^if(!def $field_2550){
			AND (
				f.id in (^list.files.foreach[;v]{'$v.field_2146'}[,])
				OR f.field_2442 = 4
			)
		}
	ORDER BY field_2136 DESC
}]

$files[^hash::create[]]
^if(!def $field_2550){
	^list.files.foreach[;v]{
		$files.[$v.field_2146][$v]
	}
}
^data.foreach[field_2146;field_2553]{
	^if(!^files.contains[$field_2146]){
		$files.[$field_2146][
			$.field_2146[$field_2146]
			$.status[field_2131]
		]
	}
}

^files.foreach[;v]{
	^continue($v.status ne 'field_2131' || !^data.contains[$v.field_2146])
	$field_2554[$data.[$v.field_2146]]
	$field_2555($field_2554.field_2442 == 4)
	$md5[^math:md5[$v.field_2146]]
	$src[/files/json/field_2556/^md5.left(1)/${md5}.json]

	^rem{Тестовый комментарий: 
		field_2442 1 -> 2 -> 3: field_2293 field_1735 field_2557 field_2558, field_104 field_2559
		field_2442 4 -> 5 -> 6: field_2560 field_2293 field_2561 field_2562, field_2563 field_117
	}
	$field_2564(0)
	^if($field_2554.field_2442 == 1){
		$field_2564(2)
	}($field_2554.field_2442 == 4){
		$field_2564(5)
	}
	$field_2565($field_2564 > 0)
	$field_2566(-f $src && def $field_2554.field_2211 && !$field_2565)
	$field_2567[]
	^if($field_2565 && -f $src){
		$now[^date::now[]]
		$field_1933[^now.sql-string[]]
		$field_1933[^field_1933.match[\TestType_591+][g]{-}]
		$field_2567[/files/json/field_2556/^md5.left(1)/${md5}.${field_1933}.json]
	}

	^continue($field_2566)
	^field_2102[0 $src]
	$field_2551[$field_2554.field_2551]
	$all[^data.select[;f]($f.field_2551 eq $field_2551)]
	$field_2568($field_2555 || $field_2554.field_690 > 5)
	^field_2102[1 $src]
	^if($field_2568 && !$field_2555 && ^all._count[] > 1){
		^all.sort[;field_2062]($field_2062.field_690)[desc]
		$f[^all.at[first]]
		$field_2568($f.field_2146 eq $v.field_2146)
		^field_2102[2 $src]
	}
	$field_2569(!$field_2565 || !$field_2568)

	^field_2102[3 $src]
	^if((!def $field_2554.field_2211 || $field_2565) && $field_2568){
		^field_2102[4 $src]
		$json[^field_2085[https://field_2570.field_1859.field_1205/field_2571/field_2392/$v.field_2146]]
		$field_2502[$json.field_98.field_98]
		$field_2502[^field_2502.trim[]]
		^field_2102[5 $src]
		^if(def $field_2502){
			$TestReport[^TestReport::create[$json]]
			$field_2502[^TestReport.field_101[]]
			^field_2102[5.1 ^field_2502.length[]  *$field_2554.field_2132* https://field_2570.field_1859.field_1205/field_2571/field_2392/$v.field_2146]
# Тестовый комментарий
			^field_2102[5.2 ^field_2502.length[] *$field_2554.field_2132*]
			^void:sql{UPDATE field_1785 SET field_2211 = '$field_2502', field_2439 = TestType_2150() WHERE field_2132 = '$field_2554.field_2132'}
			$field_2569(true)
			^field_2102[5.2 $field_2554.field_2132]
			^if($json.field_98.field_2573){
				^void:sql{UPDATE field_2129 SET field_2573 = 1 WHERE id = '$field_2554.field_2146'}
			}
		}
		^field_2102[5.5 $src]
	}

	^field_2102[6 $src]

	^if($field_2569 && (!-f $src || $field_2565)){
		$json[^field_2085[https://field_2570.field_1859.field_1205/field_2571/field_2392/$v.field_2146;1]]
		^field_2102[99 $src]
		^if(def $field_2567){
			^file:move[$src;$field_2567]
		}
		^json.save[$src]
		^field_2102[1004 $src]
		$json[^json:parse[^taint[as-is][$json]]]
		^field_2574[$field_2554;$json]
		^if($json.field_98){
			^field_2575[$v.field_2146;$json.field_98]
		}
	}
	^if($field_2569 && $field_2564){
		^void:sql{UPDATE field_2129 SET field_2442 = $field_2564 WHERE id = '$field_2554.field_2146'}
	}
}
^field_2102[END field_2107]


@field_2576[json][locals]
$result(0)
^if(def $json.field_690){
	$result(^math:ceiling($json.field_690))
	^return[]
}
^if(!$json.field_2392){^return[]}
^json.field_2392.foreach[;v]{
	^continue(!def $v.field_2577)
	$field_607[^v.field_2577.split[:;field_1695]]
	$field_2578($field_607.0 * 60 * 60 + $field_607.1 * 60 + $field_607.2)
	^if($field_2578 > $result){
		$result($field_2578)
	}
}
$result(^math:ceiling($result))


@field_2574[field_2554;json][locals]
^if($field_2554.field_2156 ne 'field_2579'){^return[]}
$field_2580(^field_2576[$json])
^if($field_2580 <= 0){^return[]}
$field_2581(^math:round($field_2580 / 60))
^void:sql{
	UPDATE
		field_2129 AS f
		JOIN field_1785 AS r ON r.uuid = f.field_2130
	SET
		f.field_2140 = TestType_2582(f.field_2139, TestType_2152 $field_2580 TestType_2308),
		r.field_690 = $field_2581
	WHERE
		f.id = '^taint[sql][$field_2554.field_2146]'
		AND r.field_2156 = 'field_2579'
}


@field_2228[field_2159][locals]
^if(!$MAIN:field_2583){
	$MAIN:field_2583[^TestType_1854.field_33[field_786=field_2584]]
	$MAIN:field_2585[^TestType_1854.field_33[field_786=field_2586]]
}
$field_2583[$MAIN:field_2583]
$field_2585[$MAIN:field_2585]

$data[^hash::create[]]

$field_2587[^hash::sql{
	SELECT
		p.field_697
	FROM
		field_2182 AS m,
		field_1975.field_1805 AS p
	WHERE
		m.field_2159 = '$field_2159'
		AND m.field_2175 IS NOT NULL
		AND p.field_674 = m.field_2175
}[$.distinct(true)]]

$field_1892[^hash::create[]]
^field_2587.foreach[field_697;field_2588]{
	^if(^field_2583.contains[$field_697]){
		$field_1892.[$field_697][$field_2588]
	}
}

^field_2587.foreach[field_697;]{
	^if(!def $data.field_192 && ^field_1892.contains[$field_697]){
		$data.field_192[$field_697]
	}{
		^if(^field_2585.contains[$field_697]){
			^if(!$data.field_1895){$data.field_1895[^hash::create[]]}
			$data.field_1895.[$field_697][]
		}
	}
}
$result[$data]


@field_2575[field_2146;data][locals]
^if(!def $data.field_2543 || !def $data.field_2541 || !def $data.field_2589){^return[]}
$field_2159[^string:sql{
	SELECT
		r.id
	FROM
		field_1785 AS r,
		field_2129 AS f
	WHERE
		r.uuid = f.field_2130
		AND f.id = '$field_2146'
}[$.field_408[]]]
^if(!def $field_2159){^return[]}
$all[^table::sql{
	SELECT
		r.field_2208, r.id, r.field_690,
		f.id AS field_2146
	FROM
		field_1785 AS r,
		field_2129 AS f
	WHERE
		r.id = '$field_2159'
		AND r.uuid = f.field_2130
}]
$field_371[^all.select($all.field_2146 eq $field_2146)]
^if($field_371.field_690 < 5){^return[]}
$field_2590[^all.select($all.field_2146 ne $field_2146)]
^if($field_2590 && ^field_2590.select($field_2590.field_690 > $field_371.field_690)){^return[]}
^void:sql{
	UPDATE
		field_1785
	SET
		field_2527 = TestType_2150(),
		field_2436 = '^taint[sql][$data.field_2589]',
		field_2540 = '$data.field_2541',
		field_2542 = '$data.field_2543'
	WHERE
		field_2208 = '$field_371.field_2208'
}

@field_2120[][locals]
$now[^date::now[]]
^if($now.hour < 11 || $now.hour > 21){^return[]}
$list[^table::sql{
	SELECT
		field_2208, field_2132, field_2269, field_2135, field_2211
	FROM
		field_1785
	WHERE
		field_2269 > 0
		AND field_2136 > 'field_2591'
		AND field_2136 > field_2157(now(), field_2151 1 day)
		AND field_2211 IS NOT NULL
		AND field_2592 IS NULL
		AND field_2211 <> 'field_171'
		AND NOT EXISTS (
			SELECT 1
			FROM field_2129 AS field_2441
			WHERE
				field_2441.field_2130 = field_1785.uuid
				AND field_2441.field_2442 IN (4, 5, 6)
		)
}]


^list.menu{
	$html[<b>TestType_2455 field_2456 «<a href="https://reports.field_1859.field_1205/item/$list.field_2132">$list.field_2135</a>»</b>^#0A^#0A$list.field_2211]
	$field_24[https://field_1970.field_2066.field_1859.field_1205/send.field_2593/?uid=field_2594&field_2595=$list.field_2269]
	^if($env:REMOTE_ADDR eq 'test_address'){
		$field_24[https://test.com]
	}
	$send[^TestApi:field_53[$field_24;
		$.text[$html]
	]]
	$field_1907[0]
	^if($send.field_2596){
		$field_1907[$send.field_2596.0.id]
	}
	^void:sql{
		UPDATE
			field_1785
		SET
			field_2592 = TestType_2150(),
			field_2597 = '$field_1907'
		WHERE
			field_2208 = $list.field_2208
	}
}

^field_44[$list]


@field_2102[text][locals]
$now[^date::now[]]
$field_2092[^now.sql-string[]	$text^#0A]
^field_2092.save[append;/field_1801/field_2102.log.p]

# Тестовый комментарий
# Тестовый комментарий
# $result(string) Тестовый комментарий
# Тестовый комментарий
@field_2219[m][locals]
$result[]
^if(!$m.field_2600){^return[$result]}
$max[^hash::create[]]
$field_2601(0)
^m.items.foreach[;v]{
	^if(!$field_2601 || $field_2601 < $v.field_690){
		$field_2601($v.field_690)
		^v.files.foreach[;field_2062]{
			^if(-f $field_2062.field_2378){
				$max[$field_2062]
				^break[]
			}
		}
	}
}
^if(!$max){^return[$result]}
$field_87[^field_2602[$max.field_2378]]

$result[<table class="field_2603">
	<tr>
		<td style="padding: field_255 field_258^;field_232: field_257 field_2604 field_2605(0,0,0,0.1)">&field_750^;</td>
		<td style="padding: field_255 field_258^;field_232: field_257 field_2604 field_2605(0,0,0,0.1)"><strong>field_2091 field_2606</strong></td>
		<td style="padding: field_255 field_258^;field_232: field_257 field_2604 field_2605(0,0,0,0.1)"><strong>field_2607 field_2608</strong></td>
		<td style="padding: field_255 field_258^;field_232: field_257 field_2604 field_2605(0,0,0,0.1)"><strong>field_2609 field_2610 field_92 field_2611, %</strong></td>
	</tr>
	^field_87.foreach[;v]{
		$minute($v.field_607 / 1254 / 60)
		<tr>
			<td style="padding: field_255 field_258^;field_232: field_233 field_2604 field_2605(0,0,0,0.1)"><span style="field_2612: 0.7">$v.name</span></td>
			<td style="padding: field_255 field_258^;field_232: field_233 field_2604 field_2605(0,0,0,0.1)">^math:round($minute)</td>
			<td style="padding: field_255 field_258^;field_232: field_233 field_2604 field_2605(0,0,0,0.1)">^field_2613[$v.field_1182]</td>
			<td style="padding: field_255 field_258^;field_232: field_233 field_2604 field_2605(0,0,0,0.1)">$v.field_2614</td>
		</tr>
	}
</table>]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2121[][locals]
$list[^table::sql{
	SELECT
		f.id AS field_2146, f.field_2130,
		r.field_2132, r.id AS field_2159, r.field_2135, r.field_2136
	FROM
		field_2129 AS f,
		field_1785 AS r
	WHERE
		f.field_2573 = 1
		AND f.field_2620 IS NULL
		AND COALESCE(f.field_2442, 0) NOT IN (4, 5, 6)
		AND r.uuid = f.field_2130
		AND r.field_2136 > TestType_2149(TestType_2150(), field_2151 10 day)
	GROUP BY r.field_2132
}]

^list.menu{
	$field_192[^table::sql{
		SELECT
			m.field_2175,
			p.field_1874, p.field_682, p.field_2621
		FROM
			field_2182 AS m,
			field_1975.field_1805 AS p
		WHERE
			m.field_2159 = '$list.field_2159'
			AND p.field_674 = m.field_2175
			AND m.field_2176 = 1
	}]
	$status(1)
	^if(!def $field_192.field_1874){
		$status(2)
	}
	^if($status == 1){
		$field_2622(^int:sql{
			SELECT
				count(*)
			FROM
				field_2182
			WHERE
				`field_2175` IS NULL
				AND field_2159 = '$list.field_2159'
		})
		^if($field_2622){
			$status(3)
		}
	}
	^if($status == 1){
		$m[^field_2216[r.field_2132 = '$list.field_2132']]
		$field_2378[]
		^m.items.foreach[;v]{
			^v.files.foreach[;field_2062]{
				^if(def $field_2062.field_2378 && -f $field_2062.field_2378){
					$field_2378[$field_2062.field_2378]
					^break[]
				}
			}
			^break(def $field_2378)
		}
		^if(def $field_2378){
			$field_2622(^self.field_2623[$field_2378])
			^if(!$field_2622){
				$status(4)
			}
		}
	}

	^if($status == 1){
		$html[^self.field_2624[$field_192;$list]]
		^mail:send[
			$.from[test@example.com]
# Тестовый комментарий
			$.field_407[$field_192.field_1874]
			$.field_693[TestType_2625 field_2626 field_2627 field_2628 field_2618 field_116 field_2629 field_712 field_2462]
			$.html[
				$.value{^html.base64[]}
				$.field_2491[base64]
			]
		]
		^void:sql{UPDATE field_2129 SET field_2620 = TestType_2150() WHERE field_2130 = '$list.field_2130'}
	}{
		^void:sql{UPDATE field_2129 SET field_2573 = '$status' WHERE field_2130 = '$list.field_2130'}
	}
}
^field_44[$list]

@field_2624[field_192;data][locals]
$field_24[https://reports.field_1859.field_1205/item/$data.field_2132]
<p>TestType_2630, $field_192.field_682!</p>

<p>TestType_2631 field_2632 field_114 field_64, field_2633, field_1211 field_1210 field_2618 <a href="$field_24">$field_24</a> field_2634 field_2619, field_2635 field_92 field_2636 field_2462 field_1215 field_1209 field_2637.</p>

<p>TestType_2638 field_2619 field_2639 field_2259 field_1210 field_2611, field_2640 field_2641 field_1218 field_92 field_2642, field_2643 field_2644 field_114 field_116 field_2645 «TestType_74 field_2627», field_1212 field_1391 field_2646 — field_1220 field_116 TestType_2647 field_92 field_2648 field_92 TestType_2649.</p>

<p>TestType_2650 field_2651 field_2652:<br />
1. TestType_2653 field_92 <a href="https://test.com">TestType_2654 field_2295 field_92 TestType_2655</a> field_116 field_2656 field_2657 «TestType_2658 field_64».<br />
2. TestType_2659 field_2660, field_2661 field_2462: field_2662 field_2663 field_109 field_2664, field_1212 field_2627 — field_120 field_2665.</p>

<p>TestType_2666 field_2667:<br />
— field_114 field_64 field_2668 field_92 field_2669 field_2670;<br />
— field_91 field_2619 field_104 field_2671 field_2672 field_2673 field_93 field_92 TestType_2649, field_2674 TestType_2647 field_2675.</p>


@field_2122[][locals]
$list[^table::sql{
	SELECT
		r.field_2208, r.field_2132, r.id AS field_2159, r.field_2135, r.field_2437,
		m.id AS field_2676, m.field_2175, m.field_2165, m.field_2453,
		f.id AS field_2146
	FROM field_1785 AS r
		JOIN field_2182 AS m ON m.field_2159 = r.id
		JOIN field_2129 AS f ON r.uuid = f.field_2130 AND (f.field_2677 is null OR m.field_2453 > f.field_2677)
	WHERE
		m.field_2453 > r.field_2437
		AND m.field_2175 IS NULL
		AND (
			(m.field_2165 IS NOT NULL AND m.field_2165 <> '')
			OR m.field_2190 > 0
		)
		AND r.field_2437 > 'field_2678'
		AND r.field_2437 > TestType_2149(TestType_2150(), field_2151 10 day)
}]
$field_2546[^hash::create[]]
^list.menu{
	^continue(^field_2546.contains[$list.field_2146])
	$field_2546.[$list.field_2146][]
	$f[^curl:load[
		$.field_24[https://field_2570.field_1859.field_1205/field_2571/field_2392/$list.field_2146]
		$.field_39(20)
		$.field_38(false)
		$.field_49[field_56]
		$.field_51[field_57#field_58]
		$.field_31[DELETE]
	]]
	^if($f.status == 1111){
		^void:sql{update field_2129 set field_2677 = now(), field_2442 = 1 WHERE id = '$list.field_2146'}
	}
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2123[]
$list[^table::sql{
	SELECT
		r.field_2132, r.id AS field_2159, r.field_2135,
		f.id AS field_2146, f.field_2442, f.field_2677
	FROM
		field_1785 AS r,
		field_2129 AS f
	WHERE
		r.uuid = f.field_2130
		AND f.field_2442 IN (2, 5)
}]

^list.menu{
	^rem{Тестовый комментарий: field_2261 field_2679 field_2680}
	^void:sql{UPDATE field_2182 SET field_2210 = 1 WHERE field_2159 = '$list.field_2159'}

	$field_2564(6)
	^if($list.field_2442 == 2){
		^rem{Тестовый комментарий: field_2261 field_2681 field_114 field_1735 field_2557 field_2558}
		^void:sql{UPDATE field_1785 SET field_2438 = 1 WHERE field_2132 = '$list.field_2132'}
		$field_2564(3)
	}{
		^rem{Тестовый комментарий: field_1391 field_2682 field_2683 field_117 field_1209 field_2684}
		^void:sql{UPDATE field_1785 SET field_2438 = 0 WHERE field_2132 = '$list.field_2132'}
	}

	^void:sql{UPDATE field_2129 SET field_2442 = $field_2564 WHERE id = '$list.field_2146'}
}


# Тестовый комментарий
# Тестовый комментарий
# $field_2688(string) Тестовый комментарий
# Тестовый комментарий
@field_2623[field_2688][locals]
$result(true)
$f[^file::load[text;$field_2688]]
$json[^json:parse[^taint[as-is][$f.text]]]
$field_2690[^hash::create[]]
^json.field_2691.foreach[k;v]{
	^if($v.field_2692){
		$field_2690.[^field_2690._count[]][$v.field_2692]
	}
}
^if(!$field_2690){^return[$result]}
$result(false)

^field_2690.foreach[k;v]{
	$v.field_2693[$v.field_2694]
	^if($v.field_2695){
		$v.field_2693[$v.field_2695.field_674]
	}
}
$stat[^hash::sql{SELECT field_2696, field_674, field_2697 FROM field_2698 WHERE field_2696 in (^field_2690.foreach[;v]{'$v.field_2693'}[,])}]
^field_2690.foreach[k;v]{
	$s[$stat.[$v.field_2693]]
	$v.field_674[$s.field_674]
	$v.field_2697($s.field_2697)
}

^field_2690.foreach[k;v]{
	^if(!def $v.field_674 && $v.field_2697 != 2){
		^if(^field_2394[$v.field_2699] ne 'field_1275' && ^field_2394[$v.field_2699] ne 'TestType_2700'){
			$result(true)
			^return[$result]
		}
	}
}



# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2124[][locals]
$limit(1004)
^field_44[1]
$list[^table::sql{
	SELECT
		m.field_2205 AS field_698, r.field_2135
	FROM
		field_2182 AS m,
		field_1785 AS r
	WHERE
		r.id = m.field_2159
		AND r.field_2320 = 0
		AND m.field_2205 > 0
		AND m.field_2205 NOT IN (select id from field_2703)
		^rem{Тестовый комментарий: AND r.field_2136 > TestType_2149(now(), field_2151 1 month)}
	GROUP BY m.field_2205
	LIMIT 1004
}]
^field_44[^list.count[]]
^if(!$list){^return[]}
$field_1899[^TestType_1854.field_33[field_786=field_2214;$.field_2179[^list.menu{$list.field_698}[,]]]]
$field_1963[^hash::sql{select id from field_2703 WHERE id in (^list.menu{$list.field_698}[,])}]

^list.menu{
	^if(!^field_1963.contains[$list.field_698]){
		^void:sql{INSERT INTO field_2703 SET id = '$list.field_698'}
	}
	$field_1891[$field_1899.[$list.field_698]]
	^if(!$field_1891){
		^void:sql{UPDATE field_2703 SET field_2704 = TestType_2150() WHERE id = '$list.field_698'}
	}{
		^void:sql{UPDATE field_2703 SET title = '$field_1891.title', field_2705 = TestType_2150() WHERE id = '$list.field_698'}
	}
}
